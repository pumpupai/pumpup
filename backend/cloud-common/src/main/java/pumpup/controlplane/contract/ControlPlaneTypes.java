package pumpup.controlplane.contract;

import module java.base;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;

/// Wire DTO records shared between tenant pods (`backend-cloud`) and the private Control Plane.
public final class ControlPlaneTypes {
  private ControlPlaneTypes() {
  }

  /// Dynamic tenant billing snapshot served by the Control Plane (static pod config lives in pod env/ConfigMap).
  ///
  /// @param plan active plan name (`FREE`, `PRO`, `MAX`)
  /// @param delinquent whether the tenant has an unpaid/failed invoice
  /// @param canStartRun whether the tenant is currently permitted to start a new run
  /// @param netBalance remaining credit balance
  /// @param nextPlan scheduled downgrade plan name, or null when none is scheduled
  /// @param nextPlanAt timestamp when `nextPlan` takes effect, or null
  /// @param cardOnFile whether a default payment method is attached in Stripe
  public record EntitlementsResp(
      String plan,
      boolean delinquent,
      boolean canStartRun,
      double netBalance,
      @Nullable String nextPlan,
      @Nullable Instant nextPlanAt,
      boolean cardOnFile) {
  }

  /// Token usage of one completed agent turn reported for Metronome metering (`runId:turn` dedupes).
  ///
  /// @param runId run hex id
  /// @param turn zero- or one-based turn index within the run
  /// @param model provider model identifier
  /// @param provider model provider name (e.g. `google`, `openai`)
  /// @param inputTokens uncached prompt tokens
  /// @param cachedInputTokens prompt tokens served from cache
  /// @param outputTokens completion tokens including reasoning/thinking
  /// @param agentId agent hex id for usage grouping
  /// @param projectId project hex id for usage grouping
  /// @param timestamp UTC instant when the turn completed
  public record RecordTurnReq(
      @NotBlank String runId,
      @PositiveOrZero int turn,
      @NotBlank String model,
      @NotBlank String provider,
      @PositiveOrZero long inputTokens,
      @PositiveOrZero long cachedInputTokens,
      @PositiveOrZero long outputTokens,
      @NotBlank String agentId,
      @NotBlank String projectId,
      @NotNull Instant timestamp) {
  }

  /// Opaque org-scoped API key to verify against the Control Plane for the authenticated tenant.
  ///
  /// @param token raw bearer API key presented by the caller
  public record VerifyApiKeyReq(@NotBlank String token) {
  }

  /// Result of verifying an opaque org API key against Clerk for the authenticated tenant.
  ///
  /// @param valid true when the key is active and belongs to the authenticated tenant
  /// @param name API key display name when valid, else null
  /// @param scopes granted API key scopes (empty when invalid)
  public record VerifyApiKeyResp(boolean valid, @Nullable String name, List<String> scopes) {
  }
}
