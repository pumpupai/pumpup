package pumpup.core.agent.tools;

import module java.base;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;

import com.vladsch.flexmark.html2md.converter.FlexmarkHtmlConverter;
import org.jsoup.Jsoup;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import pumpup.common.Utils;
import pumpup.common.exceptions.Exceptions.IntegrationException;
import pumpup.core.integration.McpUrls;

/// `ReadUrl`: the exact text of a text file at a public https URL, an HTML page as Markdown; the hosted agent's and
/// the assistant's.
@Component
@RequiredArgsConstructor
public class ReadUrlTool {

  /// Text past this many characters is cut, with a note saying so: a tool result stays in the session's history.
  static final int MAX_CHARS = 20_000;
  // the most of a body we read: a page's HTML runs far past its Markdown
  private static final int MAX_BYTES = 1 << 20;
  private static final int MAX_REDIRECTS = 5;
  /// The subtypes read as text, under `text/` or `application/`.
  private static final Set<String> TEXT_SUBTYPES = Set.of("plain", "html", "markdown", "x-markdown", "json", "xml",
      "yaml", "x-yaml");
  /// The subtype suffixes read as text, as in `application/ld+json`.
  private static final Set<String> TEXT_SUFFIXES = Set.of("json", "xml", "yaml");
  private static final Duration TIMEOUT = Duration.ofSeconds(30);
  // never follows redirects itself: each hop is checked in fetch
  private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
  private static final FlexmarkHtmlConverter HTML_TO_MARKDOWN = FlexmarkHtmlConverter.builder().build();

  private final McpUrls mcpUrls;

  /// The text at `url`, an HTML page as Markdown, kept for 6 hours (`ehcache.xml`); throws for a non-2xx answer
  /// or a non-text file, which the model reads as the tool's error.
  @Tool(name = "ReadUrl", description = AgentPrompts.READ_URL)
  @Cacheable("readUrl")
  @SneakyThrows
  public String readUrl(@ToolParam(description = AgentPrompts.READ_URL_URL) String url) {
    var response = fetch(URI.create(url));
    var type = findMediaType(response.headers());
    var body = readBody(response, type);
    // a 206 is the part the Range header asked for
    if (response.statusCode() >= 300)
      throw new IntegrationException("HTTP %d from %s".formatted(response.statusCode(), response.uri()));
    if (!isText(type))
      throw new IntegrationException("Not a text file: %s".formatted(type));
    var text = switch (type) {
      case MediaType t when t.isCompatibleWith(MediaType.TEXT_HTML) -> mkMarkdown(body, response.uri());
      case null, default -> body;
    };
    return switch (text.length() > MAX_CHARS) {
      case true ->
        "%s\n[cut at %d of %d characters]".formatted(Utils.truncate(text, MAX_CHARS), MAX_CHARS, text.length());
      case false -> text;
    };
  }

  /// The body read up to [#MAX_BYTES], as text in the response's charset or UTF-8; the stream is closed.
  private static String readBody(HttpResponse<InputStream> response, @Nullable MediaType type) throws IOException {
    var charset = Optional.ofNullable(type).map(MediaType::getCharset).orElse(StandardCharsets.UTF_8);
    try (var in = response.body()) {
      var bytes = in.readNBytes(MAX_BYTES);
      return new String(bytes, charset);
    }
  }

  /// A GET of `uri`, following up to [#MAX_REDIRECTS] redirects; every hop must be a public https URL.
  private HttpResponse<InputStream> fetch(URI uri) throws IOException, InterruptedException {
    for (var hop = 0;; hop++) {
      mcpUrls.assertPublicHttps(uri.toString());
      // a server that honours Range sends no more than we read
      var request = HttpRequest.newBuilder(uri)
          .timeout(TIMEOUT)
          .header("Range", "bytes=0-%d".formatted(MAX_BYTES - 1))
          .GET()
          .build();
      var response = HTTP.send(request, ReadUrlTool::mkTextBody);
      var location = response.headers().firstValue("Location");
      if (response.statusCode() / 100 != 3 || location.isEmpty() || hop == MAX_REDIRECTS)
        return response;
      response.body().close();
      uri = uri.resolve(location.get());
    }
  }

  /// The body as a stream for a text file; a non-text one is not downloaded.
  private static HttpResponse.BodySubscriber<InputStream> mkTextBody(HttpResponse.ResponseInfo info) {
    var type = findMediaType(info.headers());
    return switch (isText(type)) {
      case true -> HttpResponse.BodySubscribers.ofInputStream();
      case false -> HttpResponse.BodySubscribers.replacing(InputStream.nullInputStream());
    };
  }

  /// The response's `Content-Type`, null when absent; a malformed one fails the call.
  private static @Nullable MediaType findMediaType(HttpHeaders headers) {
    return headers.firstValue("Content-Type").map(MediaType::parseMediaType).orElse(null);
  }

  /// Plain text, HTML, Markdown, or a JSON, XML or YAML type; an untyped body counts as text.
  private static boolean isText(@Nullable MediaType type) {
    return switch (type) {
      // for now: a server that sends no type most likely serves a plain file
      case null -> true;
      case MediaType t when t.getSubtypeSuffix() instanceof String suffix -> TEXT_SUFFIXES.contains(suffix);
      case MediaType t -> Set.of("text", "application").contains(t.getType()) && TEXT_SUBTYPES.contains(t.getSubtype());
    };
  }

  /// The page's content as Markdown, without scripts, styles and navigation.
  private static String mkMarkdown(String html, URI uri) {
    var page = Jsoup.parse(html, uri.toString());
    page.select("script, style, nav").remove();
    return HTML_TO_MARKDOWN.convert(page.body().html());
  }
}
