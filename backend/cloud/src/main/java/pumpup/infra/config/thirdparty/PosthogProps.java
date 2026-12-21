package pumpup.infra.config.thirdparty;

import org.springframework.boot.context.properties.ConfigurationProperties;

/// PostHog analytics config (`app.third-party.posthog`).
///
/// @param apiKey The project API key (`phc_…`).
@ConfigurationProperties(prefix = "app.third-party.posthog")
public record PosthogProps(
    String apiKey) {
}
