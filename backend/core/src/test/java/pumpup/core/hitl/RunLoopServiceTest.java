package pumpup.core.hitl;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.TestPropertySource;

import pumpup.BaseIntegrationTest;
import pumpup.core.hitl.EventIngestService.ChildStart;
import pumpup.core.integration.McpExceptions.ConnectionsUnauthorizedException;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.ai.FailedFinishAdvisor.FailedFinishException;
import pumpup.infra.ai.FailedFinishAdvisor.FailedReply;
import pumpup.infra.auth.AuthUtils;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real Mongo) for the run loop end-to-end with a scripted
/// agent body: the gate round-trip to DONE, respawn on resume, and turn-retry exhaustion stopping the
/// run ERROR, plus the two bounds on the self-wake chain: one look per turn however many events it recorded, and
/// the agent-turn budget a human event resets; an unauthorized MCP connection stops the run for auto-resume. Deeper
/// agent-behaviour testing lands with the real body in pumpupai/monorepo#90.
/// Backoff is shortened so exhaustion doesn't wait out the real PT10S; the budget is lowered to three so it
/// is reachable, and the tenant line to one turn so a second run of the tenant must wait.
@TestPropertySource(properties = { "app.run-loop.enabled=true", "app.run-loop.retry-backoff=PT0.05S",
    "app.run-loop.max-agent-turns=3", "app.run-loop.max-tenant-turns=1" })
@Import(RunLoopServiceTest.ScriptedAgent.class)
class RunLoopServiceTest extends BaseIntegrationTest {

  /// The happy-path run's turn counter — the script keys off it; other runs are ignored (parked loops).
  private static final AtomicInteger TURNS = new AtomicInteger();

  /// The revived run's turn counter — its first turn records nothing, so the stall rule halts the run.
  private static final AtomicInteger REVIVED_TURNS = new AtomicInteger();

  /// Turn counters of the drain and budget runs, asserted on after the halt.
  private static final AtomicInteger CHATTY_TURNS = new AtomicInteger();
  private static final AtomicInteger TIRELESS_TURNS = new AtomicInteger();
  private static final AtomicInteger NUDGED_TURNS = new AtomicInteger();
  private static final AtomicInteger LIMITED_TURNS = new AtomicInteger();

  /// The tenant-line test: "holder" signals `HOLDING` and stays in its turn until `LET_GO`; the others count turns.
  private static final CountDownLatch HOLDING = new CountDownLatch(1);
  private static final CountDownLatch LET_GO = new CountDownLatch(1);
  private static final AtomicInteger BEHIND_TURNS = new AtomicInteger();
  private static final AtomicInteger CANCELLED_TURNS = new AtomicInteger();
  private static final AtomicInteger OUTSIDER_TURNS = new AtomicInteger();

  /// The wait test: the agent of the "kid" run that "waiter" starts, the waiter's turn count, and whether it had a
  /// turn while it waited.
  private static final AtomicReference<Agent> KID_AGENT = new AtomicReference<>();
  private static final AtomicInteger WAITER_TURNS = new AtomicInteger();
  private static final AtomicBoolean TURN_WHILE_WAITING = new AtomicBoolean();

  /// The failed-reply test: what each "cut" attempt was given — `first`, or the attempt number and failed reply.
  private static final List<String> CUT_SEEN = new CopyOnWriteArrayList<>();

  /// The unauthorized-connection test: "unauthorized" counts its turns and throws for `UNAUTHORIZED_CONNECTION`.
  private static final AtomicInteger UNAUTHORIZED_TURNS = new AtomicInteger();
  private static final AtomicReference<McpConnection> UNAUTHORIZED_CONNECTION = new AtomicReference<>();

  /// Scripted body: on the "happy" run, turn 1 opens an approval gate, turn 2 (post-answer) transitions to the terminal
  /// step; "revived" completes on its second turn, "doomed" throws every turn; "chatty" records three actions on turn 1
  /// and nothing after; "tireless" notes every turn; "nudged" notes every turn and, on turn 2, has a human note land
  /// too; "cut" fails each attempt, the first with a cut reply; "limited" records nothing but hits a tool limit every
  /// turn; "holder" stays in its turn until the test lets go; "behind", "cancelled" and "outsider" count; "waiter"
  /// notes every turn and on turn 1 starts a "kid" run and waits for it; "unauthorized" throws for an unauthorized MCP
  /// connection. Every other run gets an inert turn (halted as stalled).
  @TestConfiguration
  static class ScriptedAgent {
    /// Shadows the production `RunAgentService` bean with the by-name script above.
    @Bean
    @Primary
    RunAgent scriptedAgent(EventIngestService ingest) {
      return new RunAgent() {
        @Override
        public RunAgent.TurnResult turn(Agent agent, Run run, RunAgent.@Nullable Retry retry) throws Exception {
          return turnScripted(ingest, agent, run, retry);
        }
      };
    }

    /// One scripted turn of the run named `run.name()`.
    private static RunAgent.TurnResult turnScripted(EventIngestService ingest, Agent agent, Run run,
        RunAgent.@Nullable Retry retry) throws Exception {
      var limitHit = run.name().equals("limited");
      switch (run.name()) {
        case "happy" -> {
          switch (TURNS.incrementAndGet()) {
            case 1 -> runOpenGate(ingest, agent, run);
            case 2 -> runToComplete(ingest, agent, run);
            default -> {
            }
          }
        }
        // turn 1 is the create-spawned loop's and records nothing: the stall halt the test resumes from
        case "revived" -> {
          switch (REVIVED_TURNS.incrementAndGet()) {
            case 1 -> {
            }
            default -> runToComplete(ingest, agent, run);
          }
        }
        case "doomed" -> throw new IllegalStateException("scripted turn failure");
        // attempt 1 is a cut reply, attempt 2 another error, attempt 3 fails too
        case "cut" -> {
          var seen = switch (retry) {
            case null -> "first";
            case RunAgent.Retry(var n, var failure) when failure != null -> "%d %s".formatted(n, failure.finish());
            case RunAgent.Retry(var n, _) -> "%d none".formatted(n);
          };
          CUT_SEEN.add(seen);
          if (CUT_SEEN.size() == 1)
            throw new FailedFinishException(new FailedReply("MAX_TOKENS", "", List.of("Write")));
          throw new IllegalStateException("scripted turn failure");
        }
        case "chatty" -> {
          if (CHATTY_TURNS.incrementAndGet() == 1)
            for (var i = 0; i < 3; i++)
              runNote(ingest, agent, run, Types.Actor.AGENT);
        }
        case "tireless" -> {
          TIRELESS_TURNS.incrementAndGet();
          runNote(ingest, agent, run, Types.Actor.AGENT);
        }
        case "nudged" -> {
          runNote(ingest, agent, run, Types.Actor.AGENT);
          if (NUDGED_TURNS.incrementAndGet() == 2)
            runNote(ingest, agent, run, Types.Actor.HUMAN);
        }
        case "limited" -> LIMITED_TURNS.incrementAndGet();
        case "holder" -> {
          HOLDING.countDown();
          LET_GO.await();
        }
        case "behind" -> BEHIND_TURNS.incrementAndGet();
        case "cancelled" -> CANCELLED_TURNS.incrementAndGet();
        case "outsider" -> OUTSIDER_TURNS.incrementAndGet();
        case "waiter" -> {
          if (run.waitsForRuns())
            TURN_WHILE_WAITING.set(true);
          runNote(ingest, agent, run, Types.Actor.AGENT);
          if (WAITER_TURNS.incrementAndGet() == 1)
            ingest.startChildRuns(agent, run, KID_AGENT.get(), List.of(new ChildStart("kid", RunData.empty())),
                Run.JoinStrategy.ALL);
        }
        case "unauthorized" -> {
          UNAUTHORIZED_TURNS.incrementAndGet();
          throw new ConnectionsUnauthorizedException(List.of(UNAUTHORIZED_CONNECTION.get()));
        }
        default -> {
        }
      }
      return new RunAgent.TurnResult("nothing to do here", limitHit);
    }

    /// Record one note as `source` — an event with no transition, so the run stays on the agent's step.
    private static void runNote(EventIngestService ingest, Agent agent, Run run, Types.Actor source) {
      ingest.ingest(agent, run.id(), source, new Payload.Note("still here", false), null);
    }

    /// Open the approval gate the happy run's loop then parks on.
    private static void runOpenGate(EventIngestService ingest, Agent agent, Run run) {
      ingest.openRequest(agent, run.id(),
          new Payload.ApprovalRequested("Sign off", Map.of(), List.of(), null));
    }

    /// Transition Ready → In Progress → Complete — a run reaching DONE is proof a loop drove it.
    private static void runToComplete(EventIngestService ingest, Agent agent, Run run) {
      var inProgress = agent.steps().findStepByLabel("In Progress").orElseThrow();
      var complete = agent.steps().findStepByLabel("Complete").orElseThrow();
      ingest.ingest(agent, run.id(), Types.Actor.AGENT,
          new Payload.Action("Picked up", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()),
          inProgress.id());
      ingest.ingest(agent, run.id(), Types.Actor.AGENT,
          new Payload.Action("Wrapped up", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()),
          complete.id());
    }
  }

  @Autowired
  RunLoopService runLoopService;
  @Autowired
  EventIngestService ingest;
  @Autowired
  RunService runService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  McpConnectionRepository mcpConnections;

  private Agent agent;

  /// A demo agent on a project with no MCP connections — each test creates its own run on it, named for the script
  /// branch it drives.
  @BeforeEach
  void setUp() {
    var tenant = authAsAgent();
    var project = projectRepository
        .insert(Project.create("Demo", Project.DEFAULT_ICON, new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Demo"));
  }

  /// The gate round-trip — open, human answer, resume — drives the run through to DONE.
  @Test
  void gateRoundTripDrivesRunToDone() {
    var run = runService.createRun(agent, "happy", RunData.empty(), new Origin.ManualOrigin());

    // turn 1 opened the gate and the loop parked on it
    awaitStatus(run.id(), Run.Status.WAITING);
    var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .filter(e -> e.eventType() == EventType.APPROVAL_REQUESTED).findFirst().orElseThrow();

    // the human answer wakes the loop; turn 2 transitions to the terminal step
    ingest.answerRequest(agent, request,
        new Payload.ApprovalDecided(new Outcome(OutcomeType.APPROVE, null, null), null, null), null);

    var done = awaitStatus(run.id(), Run.Status.DONE);
    assertEquals("Complete", agent.steps().stepOf(done.currentStepId()).label());
    assertNull(done.stopReason());
  }

  /// A turn that records nothing stalls the run — halted ERROR with the agent's words as the reason — and
  /// resuming it spawns a fresh loop; only its own after-commit event drives the run onward.
  @Test
  void aStalledRunHaltsErroredAndResumesOnAFreshLoop() {
    var run = runService.createRun(agent, "revived", RunData.empty(), new Origin.ManualOrigin());

    // turn 1 recorded no event, so nothing would ever wake its loop: the stall rule halts the run
    var stalled = awaitStatus(run.id(), Run.Status.ERROR);
    assertEquals("Agent stopped without a next step: nothing to do here", stalled.stopReason());

    runService.resumeRun(run.id(), null, Types.Actor.HUMAN);

    // nothing further is ingested: only resume's own after-commit event can start the loop that finishes this
    var done = awaitStatus(run.id(), Run.Status.DONE);
    assertEquals("Complete", agent.steps().stepOf(done.currentStepId()).label());
  }

  /// Three events in one turn buy one further look, not three: the run stalls on turn 2, not turn 4.
  @Test
  void aTurnsEventsAreDrainedToOneWake() {
    var run = runService.createRun(agent, "chatty", RunData.empty(), new Origin.ManualOrigin());

    var stalled = awaitStatus(run.id(), Run.Status.ERROR);
    assertEquals("Agent stopped without a next step: nothing to do here", stalled.stopReason());
    assertEquals(2, CHATTY_TURNS.get(), "turn 1 recorded, turn 2 stalled; the extra permits bought nothing");
  }

  /// An agent that keeps recording without a human runs out of turns; a human event in the chain resets the budget.
  @Test
  void theAgentTurnBudgetHaltsTheRunAndAHumanEventResetsIt() {
    var tireless = runService.createRun(agent, "tireless", RunData.empty(), new Origin.ManualOrigin());
    var nudged = runService.createRun(agent, "nudged", RunData.empty(), new Origin.ManualOrigin());

    var exhausted = awaitStatus(tireless.id(), Run.Status.ERROR);
    assertEquals("Agent turn budget exhausted: 3 turns without a human event", exhausted.stopReason());
    assertEquals(3, TIRELESS_TURNS.get());

    // the human note landed mid-turn 2, which then counts as the first of a fresh budget: the halt is one turn later
    awaitStatus(nudged.id(), Run.Status.ERROR);
    assertEquals(4, NUDGED_TURNS.get());
  }

  /// A turn cut off by a tool limit is not a stall: the run keeps turning, recording nothing, until the turn budget.
  @Test
  void aLimitHitTurnIsNotAStall() {
    var run = runService.createRun(agent, "limited", RunData.empty(), new Origin.ManualOrigin());

    var exhausted = awaitStatus(run.id(), Run.Status.ERROR);
    assertEquals("Agent turn budget exhausted: 3 turns without a human event", exhausted.stopReason());
    assertEquals(3, LIMITED_TURNS.get());
  }

  /// Exhausting the turn retry budget stops the run ERROR with a plain stop reason, never the raw cause.
  @Test
  void anExhaustedTurnRetryStopsTheRunErrored() {
    var run = runService.createRun(agent, "doomed", RunData.empty(), new Origin.ManualOrigin());

    // every attempt throws, so the loop burns max-attempts and halts the run itself
    var errored = awaitStatus(run.id(), Run.Status.ERROR);
    var reason = errored.stopReason();
    assertNotNull(reason);
    assertTrue(reason.startsWith("The agent hit an error"), reason);
    assertFalse(reason.contains("scripted turn failure"), "the raw cause stays off the stop reason: " + reason);
    assertTrue(eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .anyMatch(e -> e.eventType() == EventType.RUN_STOPPED), "run_stopped is the single record of the halt");
  }

  /// Each retry is numbered; the attempt after a cut reply is given that reply, one after any other error none.
  @Test
  void aCutReplyIsPassedToTheNextAttemptOnly() {
    var run = runService.createRun(agent, "cut", RunData.empty(), new Origin.ManualOrigin());

    awaitStatus(run.id(), Run.Status.ERROR);

    assertEquals(List.of("first", "2 MAX_TOKENS", "3 none"), CUT_SEEN);
  }

  /// A waiting run takes no turn, though its own note woke it; the end of the wait gives it one, with a fresh turn
  /// budget: four turns before the halt, not three.
  @Test
  void aWaitingRunTurnsOnlyOnceItsWaitEndsWithAFreshBudget() {
    KID_AGENT
        .set(agentRepository.insert(Agent.create(agent.projectId(), "Kid")));
    var run = runService.createRun(agent, "waiter", RunData.empty(), new Origin.ManualOrigin());

    // the kid stalls ERROR on its first turn, which ends the wait
    var exhausted = awaitStatus(run.id(), Run.Status.ERROR);
    assertEquals("Agent turn budget exhausted: 3 turns without a human event", exhausted.stopReason());
    assertFalse(TURN_WHILE_WAITING.get(), "no turn while the wait was open");
    assertEquals(4, WAITER_TURNS.get());
    assertEquals(1, eventRepository.findByRunIdAndEventTypeIn(run.id(), Set.of(EventType.RUNS_JOINED)).size());
  }

  /// A turn that throws for an unauthorized MCP connection stops the run CANCELLED for auto-resume at once, without
  /// a retry.
  @Test
  void anUnauthorizedConnectionStopsTheRunForAutoResume() {
    var connection = mkConnection("notion", ConnectionStatus.REAUTH_REQUIRED);
    UNAUTHORIZED_CONNECTION.set(connection);
    var bound = mkBoundAgent(connection);
    var run = runService.createRun(bound, "unauthorized", RunData.empty(), new Origin.ManualOrigin());

    var stopped = awaitStatus(run.id(), Run.Status.CANCELLED);
    assertTrue(stopped.autoResume());
    assertEquals("Waiting for an admin to reconnect notion", stopped.stopReason());
    assertEquals(1, UNAUTHORIZED_TURNS.get());
  }

  /// An MCP connection of the current tenant in `status`.
  private McpConnection mkConnection(String label, ConnectionStatus status) {
    var tenant = AuthUtils.currentTenantId();
    var connection = McpConnection.createWithOAuth(label, null, "https://mcp.example.com/mcp", tenant);
    return mcpConnections.insert(connection.withStatus(status));
  }

  /// An agent on a fresh project bound to `connection`.
  private Agent mkBoundAgent(McpConnection connection) {
    var tenant = AuthUtils.currentTenantId();
    var project = Project.create("Bound", Project.DEFAULT_ICON, new ObjectId())
        .withMcpConnections(Set.of(connection.id()));
    var inserted = projectRepository.insert(project);
    return agentRepository.insert(Agent.create(inserted.id(), "Bound"));
  }

  /// Poll until the run reaches `expected` — the loop works on its own thread, so tests observe convergence.
  private Run awaitStatus(ObjectId runId, Run.Status expected) {
    return assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (true) {
        var run = runRepository.findByIdThrow(runId);
        if (run.status() == expected)
          return run;
        Thread.sleep(25);
      }
    });
  }
}
