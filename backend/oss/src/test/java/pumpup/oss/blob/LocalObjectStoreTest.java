package pumpup.oss.blob;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.util.unit.DataSize;

import pumpup.common.exceptions.Exceptions.IntegrationException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.infra.config.properties.UploadProps;
import pumpup.oss.config.OssProps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Unit tests for [LocalObjectStore] and [LocalBlobController].
class LocalObjectStoreTest {

  @TempDir
  Path tempDir;

  private LocalObjectStore store;
  private LocalBlobController controller;

  @BeforeEach
  void setUp() {
    var ossProps = new OssProps(
        new OssProps.Storage(tempDir.toString()),
        new OssProps.Auth("Org", Duration.ofDays(7)),
        new OssProps.Notifications(null, null),
        new OssProps.Telemetry(false));
    var configProps = new PUConfigProps(List.of("http://localhost:5173"), "http://localhost:8080/", "", "", false, 0,
        0, List.of());
    var uploadProps = new UploadProps(DataSize.ofMegabytes(50), Duration.ofMinutes(15), Duration.ofHours(24));
    store = new LocalObjectStore(ossProps, configProps, uploadProps);
    controller = new LocalBlobController(store);
  }

  @Test
  void storeReadCopyAndDelete() {
    var payload = "hello open source".getBytes(StandardCharsets.UTF_8);
    var result = store.store("tenant1/2026/file.txt", new ByteArrayInputStream(payload), "text/plain", payload.length);

    assertThat(result.size()).isEqualTo(payload.length);
    assertThat(result.crc32c()).isNotBlank();
    assertThat(store.read("tenant1/2026/file.txt")).isEqualTo(payload);

    store.copy("tenant1/2026/file.txt", "tenant1/2026/copy.txt");
    assertThat(store.read("tenant1/2026/copy.txt")).isEqualTo(payload);

    assertThat(store.delete("tenant1/2026/file.txt")).isTrue();
    assertThat(store.delete("tenant1/2026/file.txt")).isFalse();
  }

  @Test
  void storeRejectsTruncatedUpload() {
    var payload = "short".getBytes(StandardCharsets.UTF_8);
    assertThatThrownBy(() -> store.store("tenant1/trunc.txt", new ByteArrayInputStream(payload), "text/plain", 100))
        .isInstanceOf(IntegrationException.class)
        .hasMessageContaining("truncated");
    assertThat(tempDir.resolve("tenant1/trunc.txt")).doesNotExist();
  }

  @Test
  void rejectsPathTraversal() {
    var payload = "x".getBytes(StandardCharsets.UTF_8);
    assertThatThrownBy(() -> store.store("../escape.txt", new ByteArrayInputStream(payload), "text/plain", 1))
        .isInstanceOf(ValidationException.class);
    assertThatThrownBy(() -> store.read("../escape.txt"))
        .isInstanceOf(ValidationException.class);
  }

  @Test
  void resolveMediaReturnsInlineBytes() {
    var payload = new byte[] { 1, 2, 3, 4 };
    store.store("tenant1/doc.pdf", new ByteArrayInputStream(payload), "application/pdf", payload.length);

    var media = store.resolveMedia("tenant1/doc.pdf", "application/pdf", "up-1", "report.pdf");
    assertThat(media.getId()).isEqualTo("up-1");
    assertThat(media.getName()).isEqualTo("report.pdf");
    assertThat(media.getMimeType().toString()).isEqualTo("application/pdf");
    assertThat(media.getDataAsByteArray()).isEqualTo(payload);
  }

  @Test
  void signReadUrlAndControllerServeBlob() throws Exception {
    var payload = "blob bytes".getBytes(StandardCharsets.UTF_8);
    store.store("tenant1/hello.txt", new ByteArrayInputStream(payload), "text/plain", payload.length);

    var url = store.signReadUrl("tenant1/hello.txt", Duration.ofMinutes(15));
    assertThat(url.toString()).startsWith("http://localhost:8080/blobs/");

    var token = UUID.fromString(url.getPath().substring("/blobs/".length()));
    var response = controller.get(token);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().getContentAsByteArray()).isEqualTo(payload);

    assertThat(controller.get(UUID.randomUUID()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
  }
}
