package pumpup.ce;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import pumpup.external.TurnstileService;
import pumpup.infra.config.thirdparty.TurnstileProps;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies [TurnstileService] acts as a no-op when keys are blank (Community Edition default).
class TurnstileOptionalTest {

  @Test
  void blankKeysDisableBotProtection() {
    var service = new TurnstileService(new TurnstileProps("", ""), RestClient.builder());
    assertThat(service.siteKey()).isEmpty();
    assertThat(service.verify("").success()).isTrue();
  }
}
