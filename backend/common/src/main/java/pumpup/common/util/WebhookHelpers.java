package pumpup.common.util;

import module java.base;
import lombok.SneakyThrows;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/// Signature checks shared by inbound Standard Webhooks (Svix) deliveries: agent webhook URLs and auth-provider
/// sync webhooks.
public final class WebhookHelpers {
  private WebhookHelpers() {
  }

  /// A Standard Webhooks (Svix) delivery is genuine: one `v1,<sig>` entry of `signature` matches, and `timestamp` is
  /// within 5 minutes of `now`. Malformed input throws `IllegalArgumentException`.
  @SneakyThrows
  public static boolean isStandardWebhooksSigned(String whsecSecret, String id, String timestamp, byte[] body,
      String signature, Instant now) {
    var fresh = Math.abs(now.getEpochSecond() - Long.parseLong(timestamp)) <= 300;
    // HMAC-SHA256 over `id.timestamp.body` with the base64 key after `whsec_`
    var key = Base64.getDecoder().decode(whsecSecret.substring("whsec_".length()));
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    mac.update("%s.%s.".formatted(id, timestamp).getBytes(StandardCharsets.UTF_8));
    var expected = mac.doFinal(body);
    // constant-time match against each space-separated `v1,` entry
    return fresh && Arrays.stream(signature.split(" "))
        .filter(entry -> entry.startsWith("v1,"))
        .map(entry -> Base64.getDecoder().decode(entry.substring(3)))
        .anyMatch(candidate -> MessageDigest.isEqual(candidate, expected));
  }
}
