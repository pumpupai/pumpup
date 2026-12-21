package pumpup.infra.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Run-trigger ticker switch (`app.run-trigger`).
///
/// @param enabled Whether the 5-minute schedule tick runs — off under test, where suites drive
///        `Tasks.runDueSchedules` directly.
@Validated
@ConfigurationProperties(prefix = "app.run-trigger")
public record TriggerProps(boolean enabled) {
}
