package pumpup.core.upload;

import module java.base;

import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;

/// What we know about content types: which an upload may have, the type a file name implies, and which are text.
public final class ContentTypes {

  public static final String PDF = "application/pdf";
  /// A report's block tree (`reports.md`); its datasets are Parquet uploads.
  public static final String REPORT = "application/vnd.pumpup.report+json";
  public static final String PARQUET = "application/vnd.apache.parquet";

  /// The upload allowlist beside the text types; `frontend/src/services/uploads.ts` keeps a copy for the file picker.
  private static final Set<String> ALLOWED = Set.of(
      "image/jpeg",
      "image/png",
      "image/gif",
      "image/webp",
      PDF,
      // office formats are stored raw; Gemini can't read them directly, so the agent reads the extracted text
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
      PARQUET);

  /// Extensions `MediaTypeFactory` has no entry for but the agent's deliverables commonly use.
  private static final Map<String, String> EXTRA_TYPES = Map.of(
      "md", "text/markdown",
      "yaml", "application/yaml",
      "yml", "application/yaml",
      "parquet", PARQUET);

  private ContentTypes() {
  }

  /// Is this content type accepted at upload?
  public static boolean isAllowed(String contentType) {
    return isText(contentType) || ALLOWED.contains(contentType);
  }

  /// The content type a file name implies: our overlay first, then `MediaTypeFactory`; empty when neither knows.
  public static Optional<String> getContentType(String name) {
    var ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    return Optional.ofNullable(EXTRA_TYPES.get(ext))
        .or(() -> MediaTypeFactory.getMediaType(name).map(MediaType::toString));
  }

  /// Is this a type the agent's text tools serve verbatim, with no extraction?
  public static boolean isText(String contentType) {
    return contentType.startsWith("text/")
        || contentType.equals("application/json")
        || contentType.endsWith("+json")
        || contentType.equals("application/yaml")
        || contentType.equals("application/xml");
  }
}
