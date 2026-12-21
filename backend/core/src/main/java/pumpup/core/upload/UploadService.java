package pumpup.core.upload;

import module java.base;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.apache.tika.Tika;
import org.bson.types.ObjectId;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import pumpup.common.exceptions.Exceptions.IntegrationException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.blob.ObjectStore;
import pumpup.infra.config.properties.UploadProps;

/// Upload lifecycle over the object store: store (allowlist + stream + insert), resolve uploads to
/// signed read URLs (single + batch for the item view), and the orphan sweep. Takes resolved
/// `createdBy` so it stays agnostic to the caller's principal.
@Slf4j
@Service
public class UploadService {

  private static final Tika TIKA = new Tika();

  private final UploadRepository uploadRepository;
  private final ObjectStore objectStore;
  private final UploadExtractionService extractionService;
  private final UploadProps props;
  private final Clock clock;

  /// objectKey → signed read URL. A link is signed for twice the cache time, so a returned link has
  /// `readUrlTtl` or more left.
  private final Cache<String, String> readUrls;
  private final Duration signedFor;

  UploadService(UploadRepository uploadRepository, ObjectStore objectStore,
      UploadExtractionService extractionService, UploadProps props, Clock clock) {
    this.uploadRepository = uploadRepository;
    this.objectStore = objectStore;
    this.extractionService = extractionService;
    this.props = props;
    this.clock = clock;
    this.readUrls = Caffeine.newBuilder()
        .expireAfterWrite(props.readUrlTtl())
        .maximumSize(10_000)
        .build();
    this.signedFor = props.readUrlTtl().multipliedBy(2);
  }

  /// Result of an upload: the new upload's `id`.
  public record UploadRef(ObjectId id) {
  }

  /// A resolved upload for the client: `id`, a (never-persisted) signed read `url` that
  /// expires (refresh via `GET …/uploads/{id}`), and the content snapshot.
  public record ResolvedUpload(ObjectId id, String url, String contentType, long size) {
  }

  /// Store `content` as a `READY` upload, born extraction-settled so no second writer ever touches it.
  /// `content` must be re-readable: the stream, the extraction pass, and the checksum readback each open it.
  public Upload store(String createdBy, Resource content, String contentType, long size) {
    validate(content, contentType, size);
    var now = clock.instant();
    var objectKey = mkPath(now);
    var stored = runStore(objectKey, content, contentType, size);
    // the content snapshot (crc32c, size) is the store's readback, not the caller's claim; `now + orphanTtl` is
    // the orphan deadline, and extraction runs before insert so the doc is born settled
    var upload = Upload.create(createdBy, contentType, stored.size(), stored.crc32c(),
        objectKey, now.plus(props.orphanTtl()));
    var extracted = extractionService.runExtraction(upload, content);
    var saved = uploadRepository.insert(extracted);
    log.info("Stored upload {} ({} bytes)", saved.id(), stored.size());
    return saved;
  }

  /// Copy and save the upload of each of `files`; the copies come back unclaimed, in order, under the same labels.
  public List<Attachment> copyAttachments(List<Attachment> files) {
    var ids = files.stream().map(Types.Attachment::uploadId).toList();
    var byId = uploadRepository.findByIdIn(ids).stream().collect(Collectors.toMap(Upload::id, u -> u));
    // the object copies concurrently, then one insert
    var copies = ids.stream().map(byId::get)
        .gather(Gatherers.mapConcurrent(8, this::copy))
        .toList();
    var saved = uploadRepository.insert(copies);
    log.info("Copied {} uploads", saved.size());
    // the insert keeps the order, so each copy takes its source's label
    return IntStream.range(0, files.size())
        .mapToObj(i -> new Attachment(saved.get(i).id(), files.get(i).label()))
        .toList();
  }

  /// A new unclaimed copy of `source`, its file and extracted text copied in the store; the caller inserts it.
  public Upload copy(Upload source) {
    var now = clock.instant();
    var objectKey = mkPath(now);
    objectStore.copy(source.objectKey(), objectKey);
    // same bytes, so the same checksums
    var extraction = switch (source.extraction()) {
      case Upload.Extraction(var path, var checksum) -> {
        var extractedPath = "%s.txt".formatted(objectKey);
        objectStore.copy(path, extractedPath);
        yield new Upload.Extraction(extractedPath, checksum);
      }
      case null -> null;
    };
    return source.copyAt(objectKey, extraction, now.plus(props.orphanTtl()));
  }

  /// Store one multipart part as an upload; the part is disk-spilled, so its resource re-reads.
  public Upload storePart(String createdBy, MultipartFile part) {
    var declared = Objects.requireNonNullElse(part.getContentType(), "");
    var name = Objects.requireNonNullElse(part.getOriginalFilename(), "");
    // the file name decides: curl and most HTTP libraries declare octet-stream or nothing
    var contentType = ContentTypes.getContentType(name).orElse(declared);
    return store(createdBy, part.getResource(), contentType, part.getSize());
  }

  /// [#storePart] under the current principal, as an attachment labelled by the part's file name.
  public Attachment storeAttachment(MultipartFile part) {
    var principal = AuthUtils.getPrincipal();
    var upload = storePart(principal.getName(), part);
    var label = Objects.requireNonNullElse(part.getOriginalFilename(), "");
    return new Attachment(upload.id(), label);
  }

  /// Open the resource and stream it to the object store; a local read failure wraps as [IntegrationException].
  private ObjectStore.StoreResult runStore(String objectKey, Resource content, String contentType, long size) {
    try (var in = content.getInputStream()) {
      return objectStore.store(objectKey, in, contentType, size);
    } catch (IOException e) {
      throw new IntegrationException("Failed reading upload content for %s".formatted(objectKey), e);
    }
  }

  /// Reject a non-allowlisted content-type, an out-of-bounds size, or an image whose bytes are another type, before
  /// any object store write.
  private void validate(Resource content, String contentType, long size) {
    if (!ContentTypes.isAllowed(contentType)) {
      throw new ValidationException("Unsupported content type: " + contentType);
    }
    var max = props.maxSize().toBytes();
    if (size < 0 || size > max) {
      throw new ValidationException("Upload %d bytes out of bounds (1..%d)".formatted(size, max));
    }
    // an image goes to the model unparsed, and Gemini refuses bytes that are not the declared type
    if (contentType.startsWith("image/") && !contentType.equals(detectType(content))) {
      throw new ValidationException("Not a valid %s image".formatted(contentType));
    }
  }

  /// The content type Tika detects from `content`'s bytes.
  @SneakyThrows
  private static String detectType(Resource content) {
    try (var in = content.getInputStream()) {
      return TIKA.detect(in);
    }
  }

  /// Build the object key `{yyyy}/{mm}/{dd}/{uuid}`.
  private String mkPath(Instant now) {
    var date = LocalDate.ofInstant(now, ZoneOffset.UTC);
    return "%04d/%02d/%02d/%s".formatted(
        date.getYear(), date.getMonthValue(), date.getDayOfMonth(), UUID.randomUUID());
  }

  /// Resolve many uploads (tenant-scoped) to signed read URLs, by id; a missing or foreign id is absent.
  public Map<ObjectId, ResolvedUpload> resolveAll(Collection<ObjectId> ids) {
    return uploadRepository.findByIdIn(ids).stream()
        .map(this::resolve)
        .collect(Collectors.toMap(ResolvedUpload::id, Function.identity()));
  }

  /// Read one text upload (tenant-scoped — foreign id → not found) as UTF-8; any other content type is refused.
  public String readText(ObjectId id) {
    var upload = uploadRepository.findById(id)
        .orElseThrow(() -> new ResourceNotFoundException("Unknown upload: " + id));
    var contentType = upload.contentType();
    if (!ContentTypes.isText(contentType)) {
      throw new ValidationException("Not a text file: " + contentType);
    }
    var bytes = objectStore.read(upload.objectKey());
    return new String(bytes, StandardCharsets.UTF_8);
  }

  /// Pair the upload's signed read URL (from the stored `objectKey`, never recomputed) with the snapshot.
  public ResolvedUpload resolve(Upload upload) {
    var url = readUrls.get(upload.objectKey(), path -> objectStore.signReadUrl(path, signedFor).toString());
    return new ResolvedUpload(upload.id(), url, upload.contentType(), upload.size());
  }

  /// Hourly orphan sweep — delete the stored object then the doc for every upload past its deadline. Runs with
  /// no principal, so the scan is cross-tenant; single VM, so no distributed lock. See data-event-design.
  public void sweepOrphans() {
    var orphans = uploadRepository.findByExpiresAtBefore(clock.instant());
    if (!orphans.isEmpty())
      log.info("Orphan file sweep: deleting {} expired uploads", orphans.size());

    // Delete one orphan's blob (and its extracted-text sibling) then doc; log and continue on failure
    // so the sweep is best-effort + retried.
    orphans.forEach(upload -> {
      try {
        if (upload.extraction() instanceof Upload.Extraction extraction)
          objectStore.delete(extraction.path());
        objectStore.delete(upload.objectKey());
        uploadRepository.delete(upload);
      } catch (Exception e) {
        log.error("Failed sweeping orphan upload {} ({}); will retry next sweep", upload.id(), upload.objectKey(), e);
      }
    });
  }

}
