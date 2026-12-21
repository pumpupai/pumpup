package pumpup.core.agent.tools;

import module java.base;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.IntegrationException;
import pumpup.common.exceptions.Exceptions.ValidationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/// `ReadUrl` against a loopback server (test mode admits plain-http loopback): text as is, HTML as Markdown, a
/// followed redirect, the cut and the refusals. The suite runs with no cache (`spring.cache.type: none`).
class ReadUrlToolTest extends BaseIntegrationTest {

  private static HttpServer server;

  @Autowired
  ReadUrlTool tool;

  /// One context per case: a status, a `Content-Type` and a body.
  @BeforeAll
  static void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    serve("/page.md", 200, "text/markdown", "# Hello");
    serve("/page.html", 200, "text/html; charset=utf-8",
        "<html><body><nav>Menu</nav><script>track()</script><h2>Title</h2><p>Body text</p></body></html>");
    serve("/long", 200, "text/plain", "a".repeat(25_000));
    serve("/image", 200, "image/png", "png");
    serve("/docx", 200, "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "PK");
    serve("/missing", 404, "text/plain", "not here");
    server.createContext("/redirect", exchange -> {
      exchange.getResponseHeaders().add("Location", "/page.md");
      exchange.sendResponseHeaders(302, -1);
      exchange.close();
    });
    server.start();
  }

  /// A context answering `body` with `status` and `type`.
  private static void serve(String path, int status, String type, String body) {
    server.createContext(path, exchange -> {
      var bytes = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", type);
      exchange.sendResponseHeaders(status, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
  }

  @AfterAll
  static void stopServer() {
    server.stop(0);
  }

  @Test
  void aTextFileComesBackAsIs() {
    assertEquals("# Hello", tool.readUrl(mkUrl("/page.md")));
  }

  @Test
  void anHtmlPageComesBackAsMarkdownWithoutScriptsOrNavigation() {
    var text = tool.readUrl(mkUrl("/page.html"));

    assertThat(text).contains("Title", "Body text").doesNotContain("<p>", "Menu", "track()");
  }

  @Test
  void aRedirectIsFollowed() {
    assertEquals("# Hello", tool.readUrl(mkUrl("/redirect")));
  }

  @Test
  void aLongTextIsCutWithANote() {
    var text = tool.readUrl(mkUrl("/long"));

    assertThat(text).startsWith("a".repeat(ReadUrlTool.MAX_CHARS))
        .endsWith("\n[cut at 20000 of 25000 characters]");
  }

  @Test
  void aPrivateHostIsRefused() {
    assertThrows(ValidationException.class, () -> tool.readUrl("https://10.0.0.1/spec.json"));
  }

  @Test
  void aNonTextFileOrAnErrorStatusThrows() {
    var image = assertThrows(IntegrationException.class, () -> tool.readUrl(mkUrl("/image")));
    var docx = assertThrows(IntegrationException.class, () -> tool.readUrl(mkUrl("/docx")));
    var missing = assertThrows(IntegrationException.class, () -> tool.readUrl(mkUrl("/missing")));

    assertThat(image.getMessage()).isEqualTo("Not a text file: image/png");
    assertThat(docx.getMessage()).startsWith("Not a text file: application/vnd.openxmlformats");
    assertThat(missing.getMessage()).startsWith("HTTP 404 from ");
  }

  /// `path` on the loopback server.
  private static String mkUrl(String path) {
    return "http://127.0.0.1:%d%s".formatted(server.getAddress().getPort(), path);
  }
}
