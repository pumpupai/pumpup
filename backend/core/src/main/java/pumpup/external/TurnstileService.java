package pumpup.external;

import module java.base;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import pumpup.infra.config.thirdparty.TurnstileProps;

/// Cloudflare Turnstile: checks the widget token a public form submit carries. Disabled (no-op pass-through) when
/// either key is blank. `TestConfig` mocks this bean.
@Service
public class TurnstileService implements BotProtectionService {

  private final RestClient api;
  private final String siteKey;
  private final String secretKey;
  private final boolean enabled;

  public TurnstileService(TurnstileProps config, RestClient.Builder restClient) {
    this.api = restClient.baseUrl("https://challenges.cloudflare.com/turnstile/v0").build();
    this.siteKey = Objects.requireNonNullElse(config.siteKey(), "");
    this.secretKey = Objects.requireNonNullElse(config.secretKey(), "");
    this.enabled = !this.siteKey.isBlank() && !this.secretKey.isBlank();
  }

  @Override
  public String siteKey() {
    return enabled ? siteKey : "";
  }

  /// Cloudflare's verdict on `token`; passes unconditionally when Turnstile keys are not configured.
  @Override
  public VerifyResult verify(String token) {
    if (!enabled) {
      return new VerifyResult(true, List.of());
    }
    // no `remoteip`: behind the load balancer the client IP is not trusted
    var form = new LinkedMultiValueMap<String, String>();
    form.add("secret", secretKey);
    form.add("response", token);
    var result = api.post().uri("/siteverify")
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(form)
        .retrieve()
        .body(SiteVerifyResult.class);
    var parsed = Objects.requireNonNull(result);
    return new VerifyResult(parsed.success(), parsed.errorCodes());
  }

  /// The part of the `siteverify` reply we read: whether it passed, and Cloudflare's reasons when it did not, such as
  /// `missing-input-response` or `timeout-or-duplicate`.
  public record SiteVerifyResult(boolean success, @JsonProperty("error-codes") List<String> errorCodes) {
  }
}
