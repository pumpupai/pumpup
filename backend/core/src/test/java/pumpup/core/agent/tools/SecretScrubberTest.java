package pumpup.core.agent.tools;

import module java.base;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/// The scrubber alone: every encoding of a value becomes its `[secret:NAME]` marker, other text is untouched.
class SecretScrubberTest {

  static final String VALUE = "sk_test/12345+678";
  static final byte[] BYTES = VALUE.getBytes(StandardCharsets.UTF_8);

  final SecretScrubber scrubber = SecretScrubber.mkScrubber(Map.of("STRIPE_KEY", VALUE));

  /// Raw, URL-encoded, hex in both cases, and each base64 alphabet with and without padding.
  @Test
  void everyEncodingOfTheValueIsReplaced() {
    var hex = HexFormat.of().formatHex(BYTES);
    var forms = List.of(VALUE, URLEncoder.encode(VALUE, StandardCharsets.UTF_8), hex, hex.toUpperCase(Locale.ROOT),
        Base64.getEncoder().encodeToString(BYTES), Base64.getEncoder().withoutPadding().encodeToString(BYTES),
        Base64.getUrlEncoder().encodeToString(BYTES), Base64.getUrlEncoder().withoutPadding().encodeToString(BYTES));

    for (var form : forms)
      assertEquals("key=[secret:STRIPE_KEY];", scrubber.scrub("key=%s;".formatted(form)), form);
  }

  /// `echo $NAME | base64` encodes the value plus a newline; that text is replaced whole.
  @Test
  void base64OfTheEchoedValueIsReplaced() {
    var echoed = Base64.getEncoder().encodeToString((VALUE + "\n").getBytes(StandardCharsets.UTF_8));

    assertEquals("[secret:STRIPE_KEY]\n", scrubber.scrub(echoed + "\n"));
  }

  /// A value with a quote and a backslash is replaced in a JSON-quoted tool result, where both arrive escaped.
  @Test
  void aValueWithJsonSpecialCharactersIsReplacedInAQuotedResult() {
    var quoting = SecretScrubber.mkScrubber(Map.of("DB_PASSWORD", "pa\"ss\\word1"));

    assertEquals("\"pw=[secret:DB_PASSWORD]\\n\"", quoting.scrub("\"pw=pa\\\"ss\\\\word1\\n\""));
  }

  /// A value with a space, `*` and `~` is replaced in both URL encodings: form (`+`) and percent (`%20`).
  @Test
  void bothUrlEncodingsOfTheValueAreReplaced() {
    var encoding = SecretScrubber.mkScrubber(Map.of("DB_PASSWORD", "pa ss*wo~rd"));

    assertEquals("pw=[secret:DB_PASSWORD]", encoding.scrub("pw=pa+ss*wo%7Erd"));
    assertEquals("pw=[secret:DB_PASSWORD]", encoding.scrub("pw=pa%20ss%2Awo~rd"));
  }

  /// A value that contains another secret's value is replaced whole, not as the shorter one plus a remainder.
  @Test
  void theLongerOfTwoOverlappingValuesWins() {
    var both = SecretScrubber.mkScrubber(Map.of("SHORT", "abcd1234", "LONG", "abcd1234-and-more"));

    assertEquals("[secret:LONG] [secret:SHORT]", both.scrub("abcd1234-and-more abcd1234"));
  }

  /// Text with no secret in it comes back as it went in, with secrets or with none.
  @Test
  void textWithoutASecretIsUnchanged() {
    var text = "total 3\nsk_test/other\n";

    assertEquals(text, scrubber.scrub(text));
    assertEquals(text, SecretScrubber.mkScrubber(Map.of()).scrub(text));
  }
}
