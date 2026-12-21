package pumpup.external;

import module java.base;

/// Public-form bot protection seam (Cloudflare Turnstile in cloud, no-op/optional in OSS).
public interface BotProtectionService {

  /// Verification verdict for a submitted widget token.
  record VerifyResult(boolean success, List<String> errorCodes) {
  }

  /// Public site key rendered into the form HTML (blank when disabled).
  String siteKey();

  /// Verify a submitted bot-protection `token`.
  VerifyResult verify(String token);
}
