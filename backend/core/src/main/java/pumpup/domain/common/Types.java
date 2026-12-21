package pumpup.domain.common;

import module java.base;
import lombok.With;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.common.types.Wrappers.Pair;

import static pumpup.common.Utils.toNonNull;

/// Common value types shared across domain entities.
public class Types {
  private Types() {
  }

  // Commented-out ADT example for a Mongo-backed sum type; kept for reference, not currently used.
  /*
  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY)
  @JsonSubTypes({
    @JsonSubTypes.Type(value = JobMedia.TextNote.class, name = "TextNote"),
    @JsonSubTypes.Type(value = JobMedia.AudioNote.class, name = "AudioNote"),
    @JsonSubTypes.Type(value = JobMedia.Image.class, name = "Image"),
    @JsonSubTypes.Type(value = JobMedia.Video.class, name = "Video"),
    @JsonSubTypes.Type(value = JobMedia.Document.class, name = "Document"),
  })
  @Immutable
  public sealed interface JobMedia {
  
    Instant createdAt();
  
    UUID mediaId();
  
  //    default Optional<UUID> getUploadedId() {
  //      return switch (this) {
  //        case Image i -> Optional.of(i.image.uploadedId);
  //        case AudioNote i -> Optional.of(i.audio.uploadedId);
  //        case Video i -> Optional.of(i.video.uploadedId);
  //        default -> Optional.empty();
  //      };
  //    }
  
    record Placeholder(Instant createdAt, UUID mediaId, MediaType mediaType) implements JobMedia {
    }
  
    record TextNote(String content, Instant createdAt, UUID mediaId) implements JobMedia {
    }
  
    record AudioNote(String transcription, UploadedMedia audio, Instant createdAt, UUID mediaId) implements JobMedia {
    }
  
    record Image(UploadedMedia image, Instant createdAt, UUID mediaId) implements JobMedia {
    }
  
    record Video(UploadedMedia video, Instant createdAt, UUID mediaId) implements JobMedia {
    }
  
    record Document(UploadedMedia document, Instant createdAt, UUID mediaId) implements JobMedia {
    }
  
  }
  */

  /// Audit fields populated by Spring Data MongoDB auditing on insert/update.
  /// Localized exception to "no null after construction": the four components are null
  /// between [#empty()] and Spring auditing's pre-save population. After save, all four
  /// are non-null; treat them as such on read.
  @With
  public record Audit(
      //  @NotNull
      //  @Size(min = 1, max = 32)
      //  private String userId;  // auth-provider id

      @CreatedBy @NotNull String createdBy,

      @LastModifiedBy @NotNull String lastModifiedBy,

      @CreatedDate @NotNull Instant createdAt,

      @LastModifiedDate @NotNull Instant lastModifiedAt) {

    /// All-null sentinel — Spring Data auditing populates all four fields on first save.
    public static Audit empty() {
      // audit fields populated by Spring Data auditing on save
      return new Audit(toNonNull(null), toNonNull(null), toNonNull(null), toNonNull(null));
    }
  }

  /// The symmetric-actor triad — used as a HITL event's `source` (who fired it) and `owner` (whose
  /// state it occurred in), and as an agent state's owner. Authority enforcement is the ingest layer's job.
  public enum Actor {
    AGENT,
    HUMAN,
    PLATFORM
  }

  /// An uploaded file attached to a case: `uploadId` is the `id` from `POST /uploads`, `label` the file's
  /// required human name within the run. The signed URL is resolved at read time, never stored.
  public record Attachment(ObjectId uploadId, @NotBlank String label) {
    public Attachment {
      if (uploadId == null)
        throw new IllegalArgumentException("attachment uploadId required");
      if (label == null || label.isBlank())
        throw new IllegalArgumentException("attachment label required");
      // the label is the file's name in the run's workspace — a separator or dot-name would nest or escape the dir
      if (label.contains("/") || label.equals(".") || label.equals(".."))
        throw new IllegalArgumentException("attachment label must be a plain file name");
    }

    /// The file of `files` labelled `label`; refused when there is none.
    public static Attachment findByLabel(List<Attachment> files, String label) {
      return files.stream()
          .filter(f -> f.label().equals(label))
          .findFirst()
          .orElseThrow(() -> new ValidationException("No such file: %s".formatted(label)));
    }

    /// Union `added` onto `existing` keyed by label, added wins (existing order kept, new labels append)
    /// → `(merged, replaced)`: upload ids a same-named file (in either list) displaced, for the caller to release.
    public static Pair<List<Attachment>, List<ObjectId>> mkUnion(List<Attachment> existing, List<Attachment> added) {
      var byLabel = new LinkedHashMap<String, Attachment>();
      existing.forEach(a -> byLabel.put(a.label(), a));
      added.forEach(a -> byLabel.put(a.label(), a));
      var merged = List.copyOf(byLabel.values());
      var kept = merged.stream().map(Attachment::uploadId).collect(Collectors.toSet());
      var replaced = Stream.concat(existing.stream(), added.stream())
          .map(Attachment::uploadId)
          .filter(id -> !kept.contains(id))
          .distinct()
          .toList();
      return new Pair<>(merged, replaced);
    }
  }

  /// Atomic metadata mutation — `set` overwrites, `setOnce` writes only if absent, `unset` removes.
  /// Collections default to empty; null in → empty out. Apply semantics deferred to ingest.
  public record MetadataPatch(Document set, Document setOnce, List<String> unset) {
    /// The no-op patch — applying it leaves a metadata bag unchanged.
    public static MetadataPatch empty() {
      return new MetadataPatch(new Document(), new Document(), List.of());
    }

    public boolean isEmpty() {
      return set.isEmpty() && setOnce.isEmpty() && unset.isEmpty();
    }

    /// Apply to a metadata bag, returning a fresh copy: `set` overwrites, `setOnce` writes only when
    /// absent, `unset` removes. Never mutates the input.
    public Document applyTo(Document current) {
      var result = new Document(current);
      result.putAll(set);
      setOnce.forEach(result::putIfAbsent);
      unset.forEach(result::remove);
      return result;
    }
  }
}
