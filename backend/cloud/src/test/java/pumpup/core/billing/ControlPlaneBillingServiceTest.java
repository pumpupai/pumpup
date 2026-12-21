package pumpup.core.billing;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pumpup.common.auth.Plan;
import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;
import pumpup.controlplane.contract.ControlPlaneTypes.RecordTurnReq;
import pumpup.core.billing.BillingOperations.BillingStatus;
import pumpup.core.billing.BillingOperations.TurnUsage;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.external.PosthogService;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/// Unit tests for [ControlPlaneBillingService]: run gating, async turn forwarding, and status projection.
@ExtendWith(MockitoExtension.class)
class ControlPlaneBillingServiceTest {

  private static final Instant NOW = Instant.parse("2024-01-15T10:00:00Z");
  private static final ControlPlaneProps CP_PROPS = new ControlPlaneProps(
      "https://cloud.pumpup.com", Path.of("/var/run/secrets/control-plane/token"), "org_1");

  @Mock
  ControlPlaneApi controlPlaneApi;
  @Mock
  CloudEntitlementsCache entitlementsCache;
  @Mock
  PosthogService posthog;

  private ControlPlaneBillingService service() {
    return new ControlPlaneBillingService(controlPlaneApi, entitlementsCache, CP_PROPS, posthog,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void assertCanStartRunAllowsPermittedAndRefusesDelinquentOrNoCredits() {
    var tenantId = new ObjectId();
    var svc = service();

    when(entitlementsCache.get()).thenReturn(new EntitlementsResp("FREE", false, true, 100.0, null, null, false));
    assertThatNoException().isThrownBy(svc::assertCanStartRun);

    when(entitlementsCache.get()).thenReturn(new EntitlementsResp("PRO", true, false, 100.0, null, null, true));
    assertThatThrownBy(svc::assertCanStartRun)
        .isInstanceOf(PaymentRequiredException.class)
        .hasMessageContaining("Payment failed");
    verify(posthog).capture("limits:run_start_refused", Map.of("reason", "delinquent", "plan", Plan.PRO));

    when(entitlementsCache.get()).thenReturn(new EntitlementsResp("FREE", false, false, 0.0, null, null, false));
    assertThatThrownBy(svc::assertCanStartRun)
        .isInstanceOf(PaymentRequiredException.class)
        .hasMessageContaining("Out of credits");
    verify(posthog).capture("limits:run_start_refused", Map.of("reason", "no_credits", "plan", Plan.FREE));
  }

  @Test
  void recordTurnForwardsPayloadAndSwallowsOutageErrors() {
    var tenantId = new ObjectId();
    var projectId = new ObjectId();
    var agentId = new ObjectId();
    var runId = new ObjectId();
    var run = Run.create(projectId, agentId, "Test", "goal", RunData.empty(), new Origin.ManualOrigin())
        .withId(runId);
    var svc = service();

    svc.recordTurn(run, 3, "gemini-2.5-pro", new TurnUsage(1000, 200, 300));

    var captor = ArgumentCaptor.forClass(RecordTurnReq.class);
    verify(controlPlaneApi).recordTurn(captor.capture());
    assertThat(captor.getValue()).isEqualTo(new RecordTurnReq(
        runId.toString(), 3, "gemini-2.5-pro", "google", 1000, 200, 300,
        agentId.toString(), projectId.toString(), NOW));

    doThrow(new RuntimeException("timeout")).when(controlPlaneApi).recordTurn(any());
    assertThatNoException().isThrownBy(() -> svc.recordTurn(run, 4, "gemini-2.5-pro", new TurnUsage(10, 0, 5)));
  }

  @Test
  void getStatusMapsEntitlementsAndPortalUrl() {
    var nextAt = Instant.parse("2024-02-01T00:00:00Z");
    when(entitlementsCache.refresh()).thenReturn(new EntitlementsResp("PRO", false, true, 42.5, "FREE", nextAt, true));

    assertThat(service().getStatus()).isEqualTo(new BillingStatus(
        Plan.PRO, true, false, true, 42.5, Plan.FREE, nextAt, "https://cloud.pumpup.com/billing"));
  }
}
