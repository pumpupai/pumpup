package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Tuning for the webhook relay loop (`app.webhook-relay`).
///
/// @param enabled Whether the scheduled relay poll runs (off in tests; poll directly).
/// @param pollInterval Delay between polls.
/// @param rewind Watermark grace (N) — re-scan window above worst-case write-to-visible latency.
/// @param batchSize Max events delivered per poll.
@Validated
@ConfigurationProperties(prefix = "app.webhook-relay")
public record WebhookRelayProps(
    boolean enabled,
    @NotNull Duration pollInterval,
    @NotNull Duration rewind,
    @Positive int batchSize) {
}
