package pumpup.external;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.common.Types.Actor;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.AuthoritySnapshot;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.external.AppEvents.HitlEventRecorded;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/// A human decision is attributed to the deciding user; every other row to the tenant.
class RunAnalyticsListenerTest {

  final ObjectId tenantId = new ObjectId();
  final Run run = Run
      .create(new ObjectId(), new ObjectId(), "Offsite deposit", "a1b2", RunData.empty(),
          new Origin.ManualOrigin())
      .withId(new ObjectId());
  final PosthogService posthog = mock(PosthogService.class);
  final RunRepository runRepository = mock(RunRepository.class);
  final TenantStore tenantStore = mock(TenantStore.class);
  final RunAnalyticsListener listener = new RunAnalyticsListener(posthog, runRepository, tenantStore);

  @Test
  void aDecisionGoesToItsUserAndANoteToTheTenant() {
    when(tenantStore.get()).thenReturn(Tenant.create("org_test", "Test Org").withId(tenantId));
    when(runRepository.findByIdThrow(run.id())).thenReturn(run);
    var user = new ObjectId();
    var outcome = new Outcome(OutcomeType.APPROVE, null, null);
    var decided = new Payload.ApprovalDecided(outcome, new AuthoritySnapshot(user, Set.of()), null);

    listener.onHitlEventRecorded(new HitlEventRecorded(mkEvent(Actor.HUMAN, decided)));
    listener.onHitlEventRecorded(new HitlEventRecorded(mkEvent(Actor.AGENT, new Payload.Note("hi", false))));

    verify(posthog).captureForUser(eq("run:approval_decided"), eq(tenantId), eq(user), anyMap());
    verify(posthog).captureForTenant(eq("run:note"), eq(tenantId),
        argThat(p -> p.get("run_id").equals(run.id().toString())));
  }

  private Event mkEvent(Actor source, Payload payload) {
    return Event.of(new ObjectId(), run.agentId(), run.id(), source, source, payload).withId(new ObjectId());
  }
}
