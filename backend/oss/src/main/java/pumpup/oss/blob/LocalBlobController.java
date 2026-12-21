package pumpup.oss.blob;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/// Serves local uploads for short-lived capability tokens minted by [LocalObjectStore#signReadUrl].
@RestController
@RequiredArgsConstructor
public class LocalBlobController {

  private final LocalObjectStore objectStore;

  /// Stream the blob bound to `token`, or 404 when the token is unknown, expired, or its file was deleted.
  @GetMapping("/blobs/{token}")
  public ResponseEntity<Resource> get(@PathVariable UUID token) {
    var file = objectStore.resolveToken(token).filter(Files::isRegularFile).orElse(null);
    if (file == null) {
      return ResponseEntity.notFound().build();
    }
    var mediaType = probeMediaType(file);
    return ResponseEntity.ok()
        .contentType(mediaType)
        .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
        .body(new FileSystemResource(file));
  }

  /// Probe the file's MIME type, falling back to `application/octet-stream` when unknown.
  private static MediaType probeMediaType(Path file) {
    try {
      var probed = Files.probeContentType(file);
      return probed != null ? MediaType.parseMediaType(probed) : MediaType.APPLICATION_OCTET_STREAM;
    } catch (IOException | IllegalArgumentException _) {
      return MediaType.APPLICATION_OCTET_STREAM;
    }
  }
}
