package pumpup.external;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import pumpup.core.ai.prompts.PromptService;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;

/// The run timeline as product analytics events — one `run:<event type>` per recorded row, carrying the same `run_id`
/// as the agent traces so the two join. Payloads stay in Mongo; only the one-line summary goes.
@Component
@RequiredArgsConstructor
public class RunAnalyticsListener {

  private final AnalyticsService analytics;
  private final RunRepository runRepository;
  private final TenantStore tenantStore;

  /// Captures a recorded HITL event after commit, attributed to the person the row names (`Event.actorId`) if any.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onHitlEventRecorded(AppEvents.HitlEventRecorded e) {
    var event = e.event();
    var run = runRepository.findByIdThrow(event.runId());
    var tenantId = tenantStore.get().id();
    var name = "run:" + event.eventType().name().toLowerCase(Locale.ROOT);
    var props = mkProps(event, run, tenantId);
    event.actorId().ifPresentOrElse(
        user -> analytics.captureForUser(name, tenantId, user, props),
        () -> analytics.captureForTenant(name, tenantId, props));
  }

  /// The run keys the traces also carry, plus the row's own facts.
  static Map<String, Object> mkProps(Event event, Run run, ObjectId tenantId) {
    var publicLink = run.origin() instanceof Run.Origin.FormOrigin(_, var p) && p;
    return Map.ofEntries(
        Map.entry("tenant_id", tenantId.toString()),
        Map.entry("run_id", run.id().toString()),
        Map.entry("run_name", run.name()),
        Map.entry("agent_id", run.agentId().toString()),
        Map.entry("project_id", run.projectId().toString()),
        Map.entry("step", run.currentStepId()),
        Map.entry("origin", mkOriginName(run.origin())),
        Map.entry("public_link", publicLink),
        Map.entry("event_id", event.id().toString()),
        Map.entry("source", event.source().name().toLowerCase(Locale.ROOT)),
        Map.entry("summary", PromptService.mkPayloadSummary(event.payload())));
  }

  /// The analytics `origin` value for a run's origin.
  private static String mkOriginName(Run.Origin origin) {
    return switch (origin) {
      case Run.Origin.ManualOrigin() -> "manual";
      case Run.Origin.ScheduleOrigin() -> "schedule";
      case Run.Origin.WebhookOrigin _ -> "webhook";
      case Run.Origin.AgentOrigin _ -> "agent";
      case Run.Origin.FormOrigin _ -> "form";
    };
  }
}
