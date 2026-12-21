package pumpup.domain.run;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.project.*;
import pumpup.domain.auth.Tenant;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.io.tasks.Tasks;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

/// Schedules and trigger-created runs against a real Mongo: slot derivation on write, a due slot fires exactly
/// once (the run and the
/// `nextFireAt` advance commit together), the due scan's exclusions, the skips, and the webhook's idempotency replay.
/// The fixed clock is 10:00Z; the 09:00 America/Los_Angeles slot is 17:00Z, so "due" passes that instant in.
class ScheduleFireTest extends BaseIntegrationTest {

  private static final Instant SLOT = Instant.parse("2024-01-15T17:00:00Z");
  private static final Schedule DAILY_9_LA = new Schedule("0 9 * * *", "America/Los_Angeles", true,
      new Document("claim", "seed"), "Process the day's claims", null);

  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  Tasks tasks;

  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  McpConnectionRepository mcpConnections;

  private Tenant tenant;
  private Project project;

  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    project = projectRepository
        .insert(Project.create("Ops", Project.DEFAULT_ICON, AuthUtils.getPrincipal().userId()));
  }

  /// An agent with `schedule` set and its slot derived.
  private Agent mkScheduled(String name, Schedule schedule) {
    var agent = agentService.createAgent(project.id(), name, "", Steps.mkDefault(), new Document(), List.of());
    return agentService.updateSchedule(agent.id(), schedule);
  }

  /// A bad cron or zone fails at construction, and a cron that parses but never fires is bad input on `next`.
  @Test
  void scheduleRejectsABadCronOrZoneOnConstruction() {
    assertThrows(IllegalArgumentException.class,
        () -> new Schedule("every morning", "UTC", true, new Document(), "", null),
        "5-field cron only");
    assertThrows(DateTimeException.class,
        () -> new Schedule("0 9 * * *", "Mars/Olympus", true, new Document(), "", null),
        "IANA zone only");
    var never = new Schedule("0 0 30 2 *", "UTC", true, new Document(), "", null);
    assertThrows(ValidationException.class, () -> never.next(Instant.parse("2024-01-15T10:00:00Z")),
        "parses but never fires — bad input, not a 500");
  }

  /// Setting a schedule derives `nextFireAt` off the clock in its zone, and leaves the revision alone.
  @Test
  void updateScheduleDerivesNextFireAtInTheZoneWithoutBumpingTheVersion() {
    var scheduled = mkScheduled("Claims", DAILY_9_LA);

    var stored = Objects.requireNonNull(scheduled.schedule());
    assertEquals(SLOT, stored.nextFireAt(), "derived off the clock, in the zone");
    assertEquals("seed", stored.data().get("claim"));
    assertEquals("Process the day's claims", stored.text());
    assertEquals(1, scheduled.version(), "not agent context — the revision stays");
  }

  /// A disabled schedule has no slot, even a supplied one, and a null schedule removes it.
  @Test
  void updateScheduleDisabledHasNoSlotAndNullRemovesIt() {
    var stale = Instant.parse("2020-01-01T00:00:00Z");

    var disabled = mkScheduled("Claims", new Schedule("0 9 * * *", "UTC", false, new Document(), "", stale));
    assertNull(Objects.requireNonNull(disabled.schedule()).nextFireAt(), "a supplied slot is overridden, not trusted");

    var removed = agentService.updateSchedule(disabled.id(), null);
    assertNull(removed.schedule());
    assertNull(agentRepository.findByIdThrow(disabled.id()).schedule());
  }

  /// Firing a slot names the run after it in the schedule's zone, takes its input from the schedule, and
  /// advances `nextFireAt` to the next day's slot.
  @Test
  void fireScheduleCreatesTheSlotRunAndAdvancesTheSlot() {
    var agent = mkScheduled("Claims", DAILY_9_LA);

    var run = agentService.fireSchedule(agent, SLOT);

    assertEquals("Claims · 2024-01-15 09:00 PST", run.name(), "named after the slot, in the schedule's zone");
    var input = new RunData(new Document("claim", "seed"), List.of(), "Process the day's claims");
    assertEquals(input, run.input(), "the schedule's data and text are the run's input");
    assertEquals(new Origin.ScheduleOrigin(), run.origin());
    var advanced = Objects.requireNonNull(agentRepository.findByIdThrow(agent.id()).schedule());
    assertEquals(Instant.parse("2024-01-16T17:00:00Z"), advanced.nextFireAt(), "next day's slot");
  }

  /// The due scan skips disabled schedules and slots still ahead of `now`.
  @Test
  void findDueSkipsDisabledAndNotYetDue() {
    var due = mkScheduled("Due", DAILY_9_LA);
    mkScheduled("Disabled", DAILY_9_LA.withEnabled(false));

    assertEquals(List.of(due), agentRepository.findDue(SLOT));
    assertTrue(agentRepository.findDue(SLOT.minusSeconds(1)).isEmpty(), "slot still ahead");
  }

  /// Back-to-back ticker passes fire a due slot once — the `nextFireAt` advance makes the second a no-op.
  @Test
  void twoTickerPassesFireADueSlotOnce() {
    var agent = mkScheduled("Claims", DAILY_9_LA);

    tasks.runDueSchedules(SLOT);
    tasks.runDueSchedules(SLOT);

    setAgentAuth(tenant); // the ticker drops the principal it minted
    assertEquals(1, runRepository.findByAgentId(agent.id()).size(), "the advance makes the second pass a no-op");
  }

  /// A due slot on a tenant billing refuses is consumed unrun: `nextFireAt` advances, no run.
  @Test
  void aRefusedTenantSkipsTheSlotAndAdvances() {
    var agent = mkScheduled("Claims", DAILY_9_LA);
    doThrow(new PaymentRequiredException("Free plan credits exhausted")).when(billingOperations)
        .assertCanStartRun();

    tasks.runDueSchedules(SLOT);

    setAgentAuth(tenant); // the ticker drops the principal it minted
    assertTrue(runRepository.findByAgentId(agent.id()).isEmpty(), "no run");
    var advanced = Objects.requireNonNull(agentRepository.findByIdThrow(agent.id()).schedule());
    assertEquals(Instant.parse("2024-01-16T17:00:00Z"), advanced.nextFireAt(), "the slot is consumed");
  }

  /// A due slot on a project with an unauthorized MCP connection is consumed unrun: `nextFireAt` advances, no run.
  @Test
  void anUnauthorizedConnectionSkipsTheSlotAndAdvances() {
    var agent = mkScheduled("Claims", DAILY_9_LA);
    var connection = McpConnection.createWithOAuth("gmail", null, "https://mcp.example.com/mcp",
        tenant.id());
    var unauthorized = mcpConnections.insert(connection.withStatus(ConnectionStatus.REAUTH_REQUIRED));
    projectRepository.updateById(project.id(), a -> a.withMcpConnections(Set.of(unauthorized.id())));

    tasks.runDueSchedules(SLOT);

    setAgentAuth(tenant); // the ticker drops the principal it minted
    assertTrue(runRepository.findByAgentId(agent.id()).isEmpty(), "no run");
    var advanced = Objects.requireNonNull(agentRepository.findByIdThrow(agent.id()).schedule());
    assertEquals(Instant.parse("2024-01-16T17:00:00Z"), advanced.nextFireAt(), "the slot is consumed");
  }

  /// A repeated `Idempotency-Key` returns the run it already created rather than a second one, and a run takes the
  /// UTC receipt time as its name. The body as input and the origin are `TriggerControllerTest`'s.
  @Test
  void webhookReplayReturnsTheRunTheKeyAlreadyCreated() {
    var agent = agentService.createAgent(project.id(), "Claims", "", Steps.mkDefault(), new Document(), List.of());
    var body = new RunData(new Document("claim", "C-1"), List.of(), "");

    var first = runService.createWebhookRun(agent, body, "k1");
    var replay = runService.createWebhookRun(agent, body, "k1");
    var unkeyed = runService.createWebhookRun(agent, body, null);

    assertEquals(first.id(), replay.id(), "same key → the existing run, nothing new");
    assertEquals("Claims · 2024-01-15 10:00 UTC", unkeyed.name(), "named by the UTC receipt time");
    assertEquals(2, runRepository.findByAgentId(agent.id()).size());
  }

  /// The unique partial index is the race backstop behind the find-then-create — a concurrent second insert
  /// on the same key fails rather than duplicating the run.
  @Test
  void aSecondInsertWithTheSameKeyHitsTheUniqueIndex() {
    var agent = agentService.createAgent(project.id(), "Claims", "", Steps.mkDefault(), new Document(), List.of());
    var origin = new Origin.WebhookOrigin("k1");
    var initial = agent.steps().initialStepId();

    runRepository.insert(Run.create(project.id(), agent.id(), "one", initial, RunData.empty(), origin));
    assertThrows(DuplicateKeyException.class,
        () -> runRepository.insert(
            Run.create(project.id(), agent.id(), "two", initial, RunData.empty(), origin)),
        "the race backstop behind the replay check — a 409 at the edge");
  }
}
