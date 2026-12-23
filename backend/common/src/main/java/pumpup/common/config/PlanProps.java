package pumpup.common.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import pumpup.common.auth.Plan;

/// Numeric entitlements per billing tier (`app.plans`) — the on/off ones are `Plan.features()`. One row per
/// [Plan], so a new tier fails to compile until it has one.
@Validated
@ConfigurationProperties(prefix = "app.plans")
public record PlanProps(@Valid Limits community, @Valid Limits cloud, @Valid Limits enterprise) {

  /// One tier's numeric limits.
  ///
  /// @param maxLiveRuns Unfinished runs (RUNNING or WAITING) a tenant may hold.
  public record Limits(@Positive int maxLiveRuns) {
  }

  public Limits of(Plan plan) {
    return switch (plan) {
      case COMMUNITY -> community;
      case CLOUD -> cloud;
      case ENTERPRISE -> enterprise;
    };
  }
}
