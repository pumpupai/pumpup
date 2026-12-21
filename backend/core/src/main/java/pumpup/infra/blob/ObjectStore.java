package pumpup.infra.blob;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.content.Media;

/// Object storage seam for uploaded files: write, read, copy, delete, signed download URLs, and LLM media resolution.
public interface ObjectStore {

  /// Authoritative content snapshot read back from the store after a write.
  record StoreResult(String crc32c, long size) {
  }

  /// Stream `content` to `path` and return the stored checksum and size.
  StoreResult store(String path, InputStream content, String contentType, long size);

  /// Read the whole object at `path`.
  byte[] read(String path);

  /// Copy the object at `from` to the new path `to`.
  void copy(String from, String to);

  /// Build an LLM [Media] part for `path` (e.g. a store URI the model reads directly, or inline bytes).
  Media resolveMedia(String path, String mimeType, @Nullable String id, String name);

  /// Mint a temporary read URL for `path`, valid for `ttl`.
  URL signReadUrl(String path, Duration ttl);

  /// Delete the object at `path`; true if it existed.
  boolean delete(String path);
}
