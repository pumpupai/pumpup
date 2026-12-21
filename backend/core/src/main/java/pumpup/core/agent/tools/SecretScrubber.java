package pumpup.core.agent.tools;

import module java.base;

import org.springframework.ai.util.JsonHelper;

/// Replaces every secret value in a tool result with `[secret:NAME]`, in its raw form and its common encodings.
///
/// @param needles The texts to find, longest first.
public record SecretScrubber(List<Needle> needles) {

  private static final JsonHelper JSON = new JsonHelper();

  /// One text to find and the secret it belongs to.
  record Needle(String text, String name) {
  }

  /// The scrubber for a name → value map; only an encoding of the whole value is matched.
  public static SecretScrubber mkScrubber(Map<String, String> secrets) {
    // longest first, so a value that contains another secret's value is replaced whole
    var needles = secrets.entrySet().stream()
        .flatMap(e -> mkForms(e.getValue()).map(form -> new Needle(form, e.getKey())))
        .sorted(Comparator.comparingInt((Needle n) -> n.text().length()).reversed())
        .toList();
    return new SecretScrubber(needles);
  }

  /// The forms of one value: raw, JSON-escaped, URL-encoded (form and percent), hex, and base64 of the value with and
  /// without a trailing newline.
  private static Stream<String> mkForms(String value) {
    var bytes = value.getBytes(StandardCharsets.UTF_8);
    var hex = HexFormat.of().formatHex(bytes);
    // a tool result is JSON-quoted text, so a `"` or `\` in the value arrives escaped
    var quoted = JSON.toJson(value);
    var escaped = quoted.substring(1, quoted.length() - 1);
    // `echo $NAME | base64` encodes the value plus echo's newline, which ends differently from the value alone
    var echoed = (value + "\n").getBytes(StandardCharsets.UTF_8);
    var base64 = Stream.of(bytes, echoed).flatMap(SecretScrubber::mkBase64Forms);
    var formEncoded = URLEncoder.encode(value, StandardCharsets.UTF_8);
    // percent encoding (`curl --data-urlencode`) differs from form encoding in these three characters
    var percentEncoded = formEncoded.replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
    var plain = Stream.of(value, escaped, formEncoded, percentEncoded, hex, hex.toUpperCase(Locale.ROOT));
    return Stream.concat(plain, base64);
  }

  /// Base64 of `bytes`: standard and URL-safe alphabets, each with and without padding.
  private static Stream<String> mkBase64Forms(byte[] bytes) {
    return Stream.of(Base64.getEncoder(), Base64.getEncoder().withoutPadding(), Base64.getUrlEncoder(),
        Base64.getUrlEncoder().withoutPadding()).map(encoder -> encoder.encodeToString(bytes));
  }

  /// `text` with every needle replaced by its `[secret:NAME]` marker.
  public String scrub(String text) {
    var scrubbed = text;
    for (var needle : needles)
      scrubbed = scrubbed.replace(needle.text(), "[secret:%s]".formatted(needle.name()));
    return scrubbed;
  }
}
