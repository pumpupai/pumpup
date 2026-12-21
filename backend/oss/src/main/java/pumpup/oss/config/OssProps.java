package pumpup.oss.config;

import module java.base;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Open Source configuration (`app.oss`): local storage, file-backed auth, outbound notifications, and telemetry.
@Validated
@ConfigurationProperties(prefix = "app.oss")
public record OssProps(
    @NotNull @Valid Storage storage,
    @NotNull @Valid Auth auth,
    @NotNull @Valid Notifications notifications,
    @NotNull @Valid Telemetry telemetry) {

  /// Local filesystem blob storage (`app.oss.storage`).
  ///
  /// @param path Root directory for uploaded blobs.
  public record Storage(@NotBlank String path) {
  }

  /// File-backed password auth config (`app.oss.auth`) for SPA authentication.
  ///
  /// @param orgName Display name of the single default organization auto-created on first sign-in.
  /// @param tokenTtl Lifetime of self-issued HS256 session JWTs.
  public record Auth(
      @NotBlank String orgName,
      @NotNull Duration tokenTtl) {

    /// Ensures session JWT TTL is strictly positive.
    @AssertTrue(message = "app.oss.auth.token-ttl must be positive")
    public boolean hasPositiveTokenTtl() {
      return tokenTtl == null || (!tokenTtl.isZero() && !tokenTtl.isNegative());
    }
  }

  /// Outbound notification config (`app.oss.notifications`).
  ///
  /// @param mailFrom Sender address for SMTP emails (`spring.mail.*` configures the mail server).
  /// @param slackWebhookUrl Optional global Slack incoming webhook URL for HITL and org notices.
  public record Notifications(
      @Nullable String mailFrom,
      @Nullable String slackWebhookUrl) {
  }

  /// Anonymous heartbeat telemetry config (`app.oss.telemetry`).
  ///
  /// @param enabled When true, sends a daily anonymous heartbeat to PostHog (`numbers.pumpup.com`).
  public record Telemetry(boolean enabled) {
  }
}
