package pumpup.infra.blob;

import module java.base;
import lombok.SneakyThrows;

import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageException;

import pumpup.common.exceptions.Exceptions.IntegrationException;

/// The suite's object store: objects live in memory, so tests skip the GCS round trip. Tests that need the real
/// bucket set `app.test.real-gcs=true` (see [pumpup.infra.config.TestConfig]).
public class InMemoryObjectStore extends GcsObjectStore {

  private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

  public InMemoryObjectStore(Storage storage, String defaultBucketName) {
    super(storage, defaultBucketName);
  }

  /// The bucket's contract: no overwrite, a short write is rejected, and the crc32c is in GCS's form.
  @Override
  @SneakyThrows
  public StoreResult store(String path, InputStream content, String contentType, long size) {
    var bytes = content.readAllBytes();
    if (bytes.length != size)
      throw new IntegrationException(
          "Upload truncated: stored %d of declared %d bytes at %s".formatted(bytes.length, size, path));
    // GCS answers a failed doesNotExist precondition with 412
    if (objects.putIfAbsent(path, bytes) != null)
      throw new StorageException(412, "Object already exists at %s".formatted(path));
    var crc32c = mkCrc32c(bytes);
    return new StoreResult(crc32c, size);
  }

  /// GCS's crc32c form: base64 of the big-endian checksum.
  private static String mkCrc32c(byte[] bytes) {
    var crc = new CRC32C();
    crc.update(bytes);
    var bigEndian = ByteBuffer.allocate(4).putInt((int) crc.getValue()).array();
    return Base64.getEncoder().encodeToString(bigEndian);
  }

  @Override
  public byte[] read(String path) {
    return Optional.ofNullable(objects.get(path))
        .orElseThrow(() -> new IntegrationException("Failed reading upload from GCS at %s".formatted(path)));
  }

  @Override
  public void copy(String from, String to) {
    // GCS answers a failed doesNotExist precondition with 412
    if (objects.putIfAbsent(to, read(from)) != null)
      throw new StorageException(412, "Object already exists at %s".formatted(to));
  }

  /// A fake `https` URL: nothing fetches it outside [pumpup.core.upload.UploadServiceIntegrationTest].
  @Override
  @SneakyThrows
  public URL signReadUrl(String path, Duration ttl) {
    return URI.create("https://fake-gcs.test/%s".formatted(path)).toURL();
  }

  @Override
  public boolean delete(String path) {
    return objects.remove(path) != null;
  }
}
