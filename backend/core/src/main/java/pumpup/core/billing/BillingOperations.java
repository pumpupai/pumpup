package pumpup.core.billing;

import module java.base;
import org.jspecify.annotations.Nullable;

import pumpup.common.auth.Plan;
import pumpup.domain.run.Run;

/// Billing and usage metering seam: run gating, turn metering, and status snapshot.
public interface BillingOperations {

  /// Token counts of one agent turn, summed over its model calls: new input, cached input, and output.
  record TurnUsage(long inputTokens, long cachedInputTokens, long outputTokens) {
  }

  /// Tenant billing status snapshot returned by [#getStatus] (also the `billing.status` RPC wire type).
  record BillingStatus(
      Plan plan,
      boolean cardOnFile,
      boolean delinquent,
      boolean canStartRun,
      double remainingCredits,
      @Nullable Plan nextPlan,
      @Nullable Instant nextPlanAt,
      @Nullable String portalUrl) {
  }

  /// Refuse a run start when the tenant's billing cannot carry it (delinquent or out of credits).
  void assertCanStartRun();

  /// Record one agent turn's token usage for billing.
  void recordTurn(Run run, int turn, String model, TurnUsage usage);

  /// Billing status snapshot for the tenant, including optional external billing portal URL.
  BillingStatus getStatus();
}
