package pumpup.oss.blob;

import module java.base;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.ai.content.Media;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;

import pumpup.common.exceptions.Exceptions.IntegrationException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.blob.ObjectStore;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.infra.config.properties.UploadProps;
import pumpup.oss.config.OssProps;

/// Filesystem-backed [ObjectStore] for Open Source: streams uploads under `app.oss.storage.path`, resolves
/// LLM
/// media as inline bytes, and mints short-lived in-memory UUID download tokens served by [LocalBlobController].
@Slf4j
@Component
public class LocalObjectStore implements ObjectStore {

  private static final int COPY_BUFFER_SIZE = 8192;

  private final Path root;
  private final String backendDomain;
  private final Cache<UUID, Path> readTokens;

  public LocalObjectStore(OssProps ossProps, PUConfigProps configProps, UploadProps uploadProps) {
    this.root = Path.of(ossProps.storage().path()).toAbsolutePath().normalize();
    this.backendDomain = configProps.backendDomain().replaceAll("/+$", "");
    this.readTokens = Caffeine.newBuilder()
        .expireAfterWrite(uploadProps.readUrlTtl().multipliedBy(2))
        .maximumSize(50_000)
        .build();
  }

  /// Stream `content` to a sibling temp file while computing CRC32C and byte count, then move into place.
  @Override
  @SneakyThrows
  public StoreResult store(String path, InputStream content, String contentType, long size) {
    var target = resolvePath(path);
    var parent = Objects.requireNonNull(target.getParent(), "Upload path has no parent directory");
    Files.createDirectories(parent);
    var tempFile = Files.createTempFile(parent, ".upload-", ".tmp");
    try {
      // Stream into the temp file while computing CRC32C and exact byte length.
      var crc = new CRC32C();
      long written = 0;
      try (var out = Files.newOutputStream(tempFile)) {
        var buffer = new byte[COPY_BUFFER_SIZE];
        int read;
        while ((read = content.read(buffer)) != -1) {
          out.write(buffer, 0, read);
          crc.update(buffer, 0, read);
          written += read;
        }
      }

      if (written != size) {
        throw new IntegrationException(
            "Upload truncated: stored %d of declared %d bytes at %s".formatted(written, size, path));
      }

      Files.move(tempFile, target);
      var checksum = encodeCrc32c(crc);
      log.debug("Stored local upload {} ({} bytes, crc32c={})", path, written, checksum);
      return new StoreResult(checksum, written);
    } catch (Throwable t) {
      Files.deleteIfExists(tempFile);
      throw t;
    }
  }

  /// Encode CRC32C as big-endian 4-byte Base64, matching GCS's `crc32c` format.
  private static String encodeCrc32c(CRC32C crc) {
    var bytes = ByteBuffer.allocate(4).putInt((int) crc.getValue()).array();
    return Base64.getEncoder().encodeToString(bytes);
  }

  /// Read all bytes from `path` under `root`.
  @Override
  @SneakyThrows
  public byte[] read(String path) {
    return Files.readAllBytes(resolvePath(path));
  }

  /// Copy the stored file at `from` to `to` under `root`.
  @Override
  @SneakyThrows
  public void copy(String from, String to) {
    var src = resolvePath(from);
    var dst = resolvePath(to);
    var parent = Objects.requireNonNull(dst.getParent(), "Upload path has no parent directory");
    Files.createDirectories(parent);
    Files.copy(src, dst);
  }

  /// Build an inline-byte LLM [Media] part.
  @Override
  public Media resolveMedia(String path, String mimeType, @Nullable String id, String name) {
    var bytes = read(path);
    var builder = Media.builder()
        .mimeType(MimeType.valueOf(mimeType))
        .data(bytes)
        .name(name);
    if (id != null) {
      builder.id(id);
    }
    return builder.build();
  }

  /// Mint an unguessable short-lived capability URL served by [LocalBlobController].
  @Override
  @SneakyThrows
  public URL signReadUrl(String path, Duration ttl) {
    var resolved = resolvePath(path);
    var token = UUID.randomUUID();
    readTokens.put(token, resolved);
    return URI.create("%s/blobs/%s".formatted(backendDomain, token)).toURL();
  }

  /// Delete the object at `path`; true if it existed.
  @Override
  @SneakyThrows
  public boolean delete(String path) {
    return Files.deleteIfExists(resolvePath(path));
  }

  /// Look up a minted download `token`; empty if expired or unknown.
  Optional<Path> resolveToken(UUID token) {
    return Optional.ofNullable(readTokens.getIfPresent(token));
  }

  /// Resolve `path` relative to `root` and reject any traversal outside `root`.
  private Path resolvePath(String path) {
    var resolved = root.resolve(path).normalize();
    if (!resolved.startsWith(root) || resolved.equals(root)) {
      throw new ValidationException("Invalid upload path: %s".formatted(path));
    }
    return resolved;
  }
}
