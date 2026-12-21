package pumpup.infra.blob;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.jspecify.annotations.Nullable;

import com.google.cloud.storage.*;
import com.google.cloud.storage.Storage.BlobWriteOption;
import com.google.cloud.storage.Storage.SignUrlOption;
import org.springframework.ai.content.Media;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;

import pumpup.common.exceptions.Exceptions.IntegrationException;

/// Thin GCS object store over the shared `{projectId}-files` bucket — the only write/read/delete path
/// for uploaded files. Concrete (GCS-only, no interface); the upload contract hides it so the write
/// path can later swap to signed-URL direct upload without touching callers.
@Slf4j
@Component
@RequiredArgsConstructor
public class GcsObjectStore implements ObjectStore {

  /// `@Lazy` — defers GCS client construction off the boot path to the first file op.
  @Lazy
  private final Storage storage;
  private final String defaultBucketName;

  /// Stream `content` to `path` (never buffering the whole part), then read back the immutable object's
  /// crc32c + size. `doesNotExist` guards the minted-UUID path; a size mismatch means a truncated write.
  @Override
  public StoreResult store(String path, InputStream content, String contentType, long size) {
    var blobId = BlobId.of(defaultBucketName, path);
    var blobInfo = BlobInfo.newBuilder(blobId).setContentType(contentType).build();
    // Only the channel is a resource: writer.close() finalizes the object and flushes the wrapping
    // OutputStream's writes, so we never close `out` ourselves (that would double-close the channel).
    try (var writer = storage.writer(blobInfo, BlobWriteOption.doesNotExist())) {
      content.transferTo(Channels.newOutputStream(writer));
    } catch (IOException e) {
      throw new IntegrationException("Failed writing upload to GCS at %s".formatted(path), e);
    }
    var stored = storage.get(blobId);
    if (stored == null) {
      throw new IntegrationException("Upload missing immediately after write at %s".formatted(path));
    }
    if (stored.getSize() != size) {
      storage.delete(blobId);
      throw new IntegrationException(
          "Upload truncated: stored %d of declared %d bytes at %s".formatted(stored.getSize(), size, path));
    }
    log.debug("Stored upload {} ({} bytes, crc32c={})", path, stored.getSize(), stored.getCrc32c());
    return new StoreResult(stored.getCrc32c(), stored.getSize());
  }

  /// Read the whole object at `path` — the agent-context loader's fetch
  /// ([#90](https://github.com/pumpupai/monorepo/issues/90)).
  public byte[] read(String path) {
    try {
      return storage.readAllBytes(BlobId.of(defaultBucketName, path));
    } catch (StorageException e) {
      throw new IntegrationException("Failed reading upload from GCS at %s".formatted(path), e);
    }
  }

  /// Copy the object at `from` to the new path `to` inside GCS: the bytes never pass through the JVM.
  public void copy(String from, String to) {
    var target = BlobInfo.newBuilder(BlobId.of(defaultBucketName, to)).build();
    var request = Storage.CopyRequest.newBuilder()
        .setSource(BlobId.of(defaultBucketName, from))
        .setTarget(target, Storage.BlobTargetOption.doesNotExist())
        .build();
    // a large object takes several rewrite calls; getResult makes all of them
    storage.copy(request).getResult();
  }

  /// The object's `gs://` URI — the form Gemini reads media from directly (Vertex reads the bucket as our SA).
  public URI mkGsUri(String path) {
    return URI.create("gs://%s/%s".formatted(defaultBucketName, path));
  }

  @Override
  public Media resolveMedia(String path, String mimeType, @Nullable String id, String name) {
    var builder = Media.builder()
        .mimeType(MimeType.valueOf(mimeType))
        .data(mkGsUri(path))
        .name(name);
    if (id != null)
      builder.id(id);
    return builder.build();
  }

  /// A fresh V4-signed GET URL for `path`, valid for `ttl`. Never persisted — minted per read request.
  public URL signReadUrl(String path, Duration ttl) {
    var blobInfo = BlobInfo.newBuilder(BlobId.of(defaultBucketName, path)).build();
    return storage.signUrl(blobInfo, ttl.toSeconds(), TimeUnit.SECONDS,
        SignUrlOption.withV4Signature(), SignUrlOption.httpMethod(HttpMethod.GET));
  }

  /// Delete the object at `path`; true if it existed. The orphan sweep deletes the blob before its doc.
  public boolean delete(String path) {
    return storage.delete(BlobId.of(defaultBucketName, path));
  }
}
