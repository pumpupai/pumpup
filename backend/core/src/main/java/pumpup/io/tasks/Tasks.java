package pumpup.io.tasks;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jmx.export.annotation.ManagedOperation;
import org.springframework.jmx.export.annotation.ManagedResource;
import org.springframework.stereotype.Component;

import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.summary.SummaryService;
import pumpup.core.upload.UploadService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectRepository;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.config.properties.TriggerProps;
import pumpup.infra.config.properties.WebhookRelayProps;
import pumpup.io.webhook.WebhookRelay;

/// Scheduled maintenance jobs, run without an ambient tenant principal (each pass sets and clears its own).
/// See `ignored/` for prior agent and task/event-sync implementations this may absorb.
/// NOTE: move into a separate tasks package if this grows unwieldy.
// all fixed-delay jobs share one scheduler thread (a slow one starves the rest): the relay poll is the only one,
// use cron for anything else
// the `clearContext()` calls are deliberate belt and braces: a leaked principal has scoped a cross-tenant pass before
@Slf4j
@RequiredArgsConstructor
//@Profile({"api"})
@Component
@ManagedResource(objectName = "pumpup:type=Admin,name=Tasks")
public class Tasks {

  private final TenantStore tenantStore;
  private final Clock clock;
  private final UploadService uploadService;
  private final RunWorkspaceService workspaceService;
  private final AnalyticsService analytics;
  private final AgentRepository agentRepository;
  private final EventIngestService eventIngestService;
  private final TriggerProps triggerProps;
  private final WebhookRelay webhookRelay;
  private final WebhookRelayProps webhookRelayProps;
  private final ProjectRepository projectRepository;
  private final SummaryService summaryService;

  /// Fires every 5 minutes; escalates to the hourly task on the hour, otherwise runs the five-minute task.
  @Scheduled(cron = "0 */5 * * * *")
  public void mainUserScheduler() {
    var now = LocalDateTime.now(clock);
    var nowI = clock.instant().truncatedTo(ChronoUnit.MINUTES);

    // todo - daily and weekly need to become tz-aware...
    Consumer<Instant> fun = switch (now) {
      //      case LocalDateTime n when
      //        (n.getDayOfWeek() == DayOfWeek.MONDAY && n.getHour() == 8 && n.getMinute() == 0) -> this::weeklyTask;
      //      case LocalDateTime n when
      //        (n.getHour() == 8 && n.getMinute() == 0) -> this::dailyTask;
      //      case LocalDateTime n when
      //        (n.getHour() % 6 == 0 && n.getMinute() == 0) -> this::sixHourlyTask;
      case LocalDateTime n when (n.getMinute() == 0) -> this::hourlyTask;
      case LocalDateTime _ -> this::fiveMinuteTask;
    };

    // no ambient principal on a scheduler thread; clear defensively before and after dispatch
    SecurityContextHolder.clearContext();
    log.trace("mainUserScheduler starting");
    fun.accept(nowI);
    log.trace("mainUserScheduler completed");
    SecurityContextHolder.clearContext();
  }

  /// Hourly orphan-upload sweep — principal-less so the scan is cross-tenant (single VM, no lock needed).
  @Scheduled(cron = "0 0 * * * *")
  public void sweepOrphanUploads() {
    SecurityContextHolder.clearContext();
    uploadService.sweepOrphans();
  }

  /// Daily 04:00 workspace sweep — principal-less so the run lookup is cross-tenant. Also an admin JMX operation
  /// (`mise run //infra:jmx-tunnel`, then jmxterm) to sweep on demand.
  @Scheduled(cron = "0 0 4 * * *")
  @ManagedOperation(description = "Sweep the workspace and scratch dirs of gone or long-finished runs now")
  public void sweepWorkspaces() {
    SecurityContextHolder.clearContext();
    workspaceService.sweep();
  }

  /// Write the stale Playbook summaries of every project now, one at a time under its tenant's system principal. An
  /// admin
  /// JMX operation, for the projects made before summaries.
  @ManagedOperation(description = "Write the stale Playbook summaries of every project now")
  public String refreshAllSummaries() {
    SecurityContextHolder.clearContext();
    var count = new AtomicInteger();
    runAsTenant("refreshAllSummaries", _ -> projectRepository.findAll().forEach(project -> {
      summaryService.refresh(project.id());
      count.incrementAndGet();
    }));
    return "Refreshed %d projects".formatted(count.get());
  }

  /// Five-minute schedule tick — the floor every agent cron collapses onto. Off under test.
  @Scheduled(cron = "0 */5 * * * *")
  public void fireDueSchedules() {
    if (triggerProps.enabled())
      runDueSchedules(clock.instant());
  }

  /// Webhook relay poll — principal-less so the event scan is cross-tenant. Off under test.
  @Scheduled(fixedDelayString = "${app.webhook-relay.poll-interval}")
  public void pollWebhookRelay() {
    // fixed delay: the next poll waits for this one, on the scheduler's own thread, so polls never overlap
    if (webhookRelayProps.enabled())
      webhookRelay.pollOnce();
  }

  /// Fire every due agent slot under the tenant's system principal; one failure logs and moves on.
  /// The scheduler's concurrency limit of 1 keeps passes serial, so no two ticks race on a slot.
  public void runDueSchedules(Instant now) {
    SecurityContextHolder.clearContext();
    for (var agent : agentRepository.findDue(now)) {
      runAsTenant("fireSchedule " + agent.id(), _ -> eventIngestService.fireSchedule(agent, now));
    }
  }

  /// Hourly pass: task reminders then event sync.
  private void hourlyTask(Instant now) {
    log.debug("hourlyTask running");
    runTaskReminders(now);
  }

  /// Five-minute pass: task reminders then event sync.
  private void fiveMinuteTask(Instant now) {
    log.trace("fiveMinuteTask running");
    // run first as user-visible & time-sensitive
    //runTaskReminders(now);
  }

  /// Per-tenant task-reminder pass — currently a stub that only logs; not implemented yet.
  private void runTaskReminders(Instant now) {
    runAsTenant("taskReminders", t -> {
      log.debug("Running reminders for tenant: {}", t.id());
    });
  }

  /// Runs `body` under the tenant's system principal when provisioned; a failure logs and reports so the caller
  /// moves on.
  private void runAsTenant(String name, Consumer<Tenant> body) {
    tenantStore.find().ifPresent(tenant -> {
      try {
        var token = AuthUtils.getOrgSystemToken(tenant);
        AuthUtils.setCurrentAuthExplicitly(token);
        // todo - use structured concurrency and scoped vals to run in parallel
        //  per thread here to wait and return results??
        //authService.runScoped(() -> runTenantFunc.accept(tenant));
        body.accept(tenant);
      } catch (ConflictException e) {
        // a business refusal (the live-run cap): the next tick retries, nothing to report
        log.warn("Skipped {} task for tenant {}: {}", name, tenant.id(), e.getMessage());
      } catch (Exception e) {
        log.error("Error running {} task for tenant {}, moving to next: {}", name, tenant.id(), e.toString());
        analytics.captureException(e, "scheduled");
      } finally {
        SecurityContextHolder.clearContext();
      }
    });
  }

}
