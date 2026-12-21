package pumpup.core.billing;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import pumpup.common.Utils;
import pumpup.common.auth.Plan;
import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.RecordTurnReq;
import pumpup.domain.run.Run;
import pumpup.external.PosthogService;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

/// Thin cloud [BillingOperations] proxy delegating run gating, turn metering, and status to the Control Plane.
@Slf4j
@RequiredArgsConstructor
@Service
public class ControlPlaneBillingService implements BillingOperations {

  /// The rate card's provider for our Gemini models; its `google` rows cover every Gemini model we use.
  public static final String PROVIDER = "google";

  private final ControlPlaneApi controlPlaneApi;
  private final CloudEntitlementsCache entitlementsCache;
  private final ControlPlaneProps controlPlaneProps;
  private final PosthogService posthog;
  private final Clock clock;

  /// Refuses a run start when cached Control Plane entitlements disallow it (delinquent or Free out of credits).
  @Override
  public void assertCanStartRun() {
    var ent = entitlementsCache.get();
    if (ent.canStartRun()) {
      return;
    }
    var plan = Plan.valueOf(ent.plan());
    if (ent.delinquent()) {
      posthog.capture("limits:run_start_refused", Map.of("reason", "delinquent", "plan", plan));
      throw new PaymentRequiredException("Payment failed, update the card to start runs");
    }
    posthog.capture("limits:run_start_refused", Map.of("reason", "no_credits", "plan", plan));
    throw new PaymentRequiredException("Out of credits, upgrade to start runs");
  }

  /// Forwards one agent turn's token usage to the Control Plane asynchronously; failures log WARN and the turn stands.
  @Override
  @Async
  public void recordTurn(Run run, int turn, String model, TurnUsage usage) {
    var req = new RecordTurnReq(
        run.id().toString(),
        turn,
        model,
        PROVIDER,
        usage.inputTokens(),
        usage.cachedInputTokens(),
        usage.outputTokens(),
        run.agentId().toString(),
        run.projectId().toString(),
        clock.instant());
    try {
      controlPlaneApi.recordTurn(req);
    } catch (RuntimeException e) {
      log.warn("Control Plane recordTurn failed for run {} turn {}, tokens unbilled", run.id(), turn, e);
    }
  }

  /// Maps fresh Control Plane entitlements into a [BillingStatus] with external portal URL; refreshes the pod's cache.
  @Override
  public BillingStatus getStatus() {
    var ent = entitlementsCache.refresh();
    return new BillingStatus(
        Plan.valueOf(ent.plan()),
        ent.cardOnFile(),
        ent.delinquent(),
        ent.canStartRun(),
        ent.netBalance(),
        Utils.mapIfNonNull(ent.nextPlan(), Plan::valueOf),
        ent.nextPlanAt(),
        controlPlaneProps.billingPortalUrl());
  }
}
