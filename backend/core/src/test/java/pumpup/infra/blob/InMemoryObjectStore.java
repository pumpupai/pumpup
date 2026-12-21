package pumpup.infra.blob;

import module java.base;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.content.Media;
import org.springframework.util.MimeType;

import pumpup.common.exceptions.Exceptions.IntegrationException;

/// Pure in-memory [ObjectStore] for core tests — no cloud store or filesystem dependency.
public class InMemoryObjectStore implements ObjectStore {

  private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

  /// No overwrite, short write rejected, and crc32c encoded as base64 big-endian.
  @Override
  @SneakyThrows
  public StoreResult store(String path, InputStream content, String contentType, long size) {
    var bytes = content.readAllBytes();
    if (bytes.length != size)
      throw new IntegrationException(
          "Upload truncated: stored %d of declared %d bytes at %s".formatted(bytes.length, size, path));
    if (objects.putIfAbsent(path, bytes) != null)
      throw new IntegrationException("Object already exists at %s".formatted(path));
    return new StoreResult(mkCrc32c(bytes), size);
  }

  private static String mkCrc32c(byte[] bytes) {
    var crc = new CRC32C();
    crc.update(bytes);
    var bigEndian = ByteBuffer.allocate(4).putInt((int) crc.getValue()).array();
    return Base64.getEncoder().encodeToString(bigEndian);
  }

  @Override
  public byte[] read(String path) {
    return Optional.ofNullable(objects.get(path))
        .orElseThrow(() -> new IntegrationException("Object not found at %s".formatted(path)));
  }

  @Override
  public void copy(String from, String to) {
    if (objects.putIfAbsent(to, read(from)) != null)
      throw new IntegrationException("Object already exists at %s".formatted(to));
  }

  @Override
  public Media resolveMedia(String path, String mimeType, @Nullable String id, String name) {
    var builder = Media.builder()
        .mimeType(MimeType.valueOf(mimeType))
        .data(URI.create("mem://%s".formatted(path)))
        .name(name);
    if (id != null) {
      builder.id(id);
    }
    return builder.build();
  }

  @Override
  @SneakyThrows
  public URL signReadUrl(String path, Duration ttl) {
    return URI.create("https://fake-blob.test/%s".formatted(path)).toURL();
  }

  @Override
  public boolean delete(String path) {
    return objects.remove(path) != null;
  }
}
