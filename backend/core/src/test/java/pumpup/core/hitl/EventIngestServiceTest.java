package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import pumpup.BaseIntegrationTest;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectTypes;
import pumpup.domain.run.*;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run.Origin;
import pumpup.external.AppEvents;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real replica-set Mongo) for the ingest engine: explicit-run
/// resolution (load-or-404), atomic transition rollback, concurrent same-run write retry, gate
/// open/answer semantics, and run materialization. Governed data (metadata patch + attachments) rides
/// inside an `action` payload — the only event that mutates the run.
@RecordApplicationEvents
class EventIngestServiceTest extends BaseIntegrationTest {

  @Autowired
  EventIngestService ingest;
  @Autowired
  ApplicationEvents applicationEvents;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  RunService runService;

  private Tenant tenant;
  private Agent demo;
  private ObjectId runId;
  /// Step ids are minted per agent, so the demo graph's are captured here rather than hardcoded.
  private String ready;
  private String inProgress;
  private String complete;
  private String error;

  /// Tenant, demo agent (Ready / In Progress / Complete / Error step ids captured), and a fresh
  /// run on it.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    demo = agentRepository.insert(Agent.create(new ObjectId(), "Demo"));
    ready = demo.steps().initialStepId();
    inProgress = demo.steps().findStepByLabel("In Progress").orElseThrow().id();
    complete = demo.steps().findStepByLabel("Complete").orElseThrow().id();
    error = demo.steps().findStepByLabel("Error").orElseThrow().id();
    runId = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// A canned `approval_requested` payload with no recommendation.
  private Payload approval() {
    return new Payload.ApprovalRequested("Refund $240", Map.of("amount", "240"), List.of(), null);
  }

  /// Ingest an `action` that mutates the run — carries the working-data patch + an optional transition.
  private Event ingestAction(String description, MetadataPatch patch, String transitionsTo) {
    var working = new WorkingPatch(patch, List.of());
    var payload = new Payload.Action(description, new Document(), working, OutputPatch.empty(), List.of());
    return ingest.ingest(demo, runId, Types.Actor.AGENT, payload, transitionsTo);
  }

  /// Ingest an `action` that publishes `output`, and reload the run.
  private Run ingestOutput(OutputPatch output) {
    var payload = new Payload.Action("published", new Document(), WorkingPatch.empty(), output, List.of());
    ingest.ingest(demo, runId, Types.Actor.AGENT, payload, null);
    return runRepository.findByIdThrow(runId);
  }

  /// An output patch writes output data and text and leaves working alone; a null text keeps the text, `""`
  /// clears it.
  @Test
  void outputPatchPublishesDataAndReplacesKeepsOrClearsTheText() {
    var data = new MetadataPatch(new Document("total", 42), new Document(), List.of());

    var published = ingestOutput(new OutputPatch(data, List.of(), List.of(), "# Result"));
    assertEquals(42, published.output().data().get("total"));
    assertEquals("# Result", published.output().text());
    assertTrue(published.working().data().isEmpty(), "an output patch does not touch working data");

    var kept = ingestOutput(new OutputPatch(Types.MetadataPatch.empty(), List.of(), List.of(), null));
    assertEquals("# Result", kept.output().text(), "null text = unchanged");

    var cleared = ingestOutput(new OutputPatch(Types.MetadataPatch.empty(), List.of(), List.of(), ""));
    assertEquals("", cleared.output().text(), "empty text = cleared");
    assertEquals(42, cleared.output().data().get("total"), "clearing the text keeps the data");
  }

  /// Answer `request` with a human approval decision — no transition.
  private Event answer(Event request) {
    var payload = new Payload.ApprovalDecided(new Outcome(OutcomeType.APPROVE, null, null), null, null);
    return ingest.answerRequest(demo, request, payload, null);
  }

  /// Every durable event — including `setUp`'s `run_created` — publishes exactly one
  /// `HitlEventRecorded`, lifecycle included.
  @Test
  void publishesHitlEventRecordedPerIngest() {
    var request = ingest.openRequest(demo, runId, approval());
    var decided = answer(request);
    var note = ingest.ingest(demo, runId, Types.Actor.AGENT, new Payload.Note("fyi", false), null);

    // setUp's createRun publishes too — every durable event goes through the one insert path
    var created = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.of(1)).getFirst();
    var published = applicationEvents.stream(AppEvents.HitlEventRecorded.class)
        .map(e -> e.event().id()).toList();
    assertEquals(List.of(created.id(), request.id(), decided.id(), note.id()), published,
        "every durable event publishes exactly once, lifecycle included");
  }

  /// Generic `ingest` rejects request, response and lifecycle payloads — each has its own dedicated
  /// entry point.
  @Test
  void genericIngestRejectsRequestResponseAndLifecyclePayloads() {
    var response = new Payload.ApprovalDecided(new Outcome(OutcomeType.APPROVE, null, null), null, null);
    var lifecycle = new Payload.RunStopped(Run.Status.DONE, null, null, null);

    assertThrows(IllegalArgumentException.class,
        () -> ingest.ingest(demo, runId, Types.Actor.AGENT, approval(), null),
        "requests go through openRequest");
    assertThrows(IllegalArgumentException.class,
        () -> ingest.ingest(demo, runId, Types.Actor.HUMAN, response, null),
        "responses go through answerRequest");
    assertThrows(IllegalArgumentException.class,
        () -> ingest.ingest(demo, runId, Types.Actor.PLATFORM, lifecycle, null),
        "lifecycle events are recorded by their run ops");
  }

  /// An illegal transition target records nothing and leaves the run on its step — validate-first.
  @Test
  void illegalTransitionRecordsNothing() {
    assertThrows(ConflictException.class, () -> ingestAction("advance", Types.MetadataPatch.empty(), "nowhere"));

    // validate-first: nothing lands on the log, the run stays on its step
    var recorded = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.unlimited())
        .stream().anyMatch(e -> e.eventType() == Event.EventType.ACTION);
    assertFalse(recorded, "illegal transition records nothing");
    assertEquals(ready, runRepository.findById(runId).orElseThrow().currentStepId(),
        "the run stays on its step");
  }

  /// An action's transition and metadata patch apply together, closing the run on a terminal step.
  @Test
  void actionTransitionAndPatchAdvanceAndCloseRun() {
    ingestAction("start", Types.MetadataPatch.empty(), inProgress);
    var patch = new MetadataPatch(new Document("result", "ok"), new Document(), List.of());
    var result = ingestAction("done", patch, complete);

    var run = runRepository.findById(result.runId()).orElseThrow();
    assertEquals(complete, run.currentStepId());
    assertEquals(Run.Status.DONE, run.status(), "terminal state closes the run");
    assertNull(run.stopReason(), "a COMPLETE-group close carries no reason");
    assertEquals("ok", run.working().data().get("result"), "the action's patch lands in working data");
    assertTrue(run.output().data().isEmpty(), "nothing is output until the agent publishes");
  }

  /// Entering a FAILED-group terminal step closes the run DONE, not halted, and stamps the failure reason and
  /// group on the stop event.
  @Test
  void aFailedGroupTerminalEntryClosesDoneWithTheFailureRecorded() {
    ingestAction("start", Types.MetadataPatch.empty(), inProgress);
    ingestAction("gave up", Types.MetadataPatch.empty(), error);

    var run = runRepository.findById(runId).orElseThrow();
    assertEquals(Run.Status.DONE, run.status(), "status is the execution axis — the run finished");
    assertEquals("Run ended on failure step: Error", run.stopReason());
    var stopped = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.unlimited()).stream()
        .filter(e -> e.eventType() == Event.EventType.RUN_STOPPED).findFirst().orElseThrow();
    assertTrue(stopped.payload() instanceof Payload.RunStopped(var status, var stepId, var group, var reason)
        && status == Run.Status.DONE && error.equals(stepId) && group == ProjectTypes.StepGroup.FAILED
        && "Run ended on failure step: Error".equals(reason),
        "the stop event stamps the closing step, its FAILED group, and the reason");
    assertThrows(ConflictException.class, () -> runService.resumeRun(runId, null, Types.Actor.HUMAN),
        "a run that closed on a failure step is DONE, not halted — resume has nothing to revive");
  }

  /// A closed run still accepts a metadata-only action but rejects any further transition.
  @Test
  void closedRunRejectsTransitionButAllowsMetadataPatch() {
    ingestAction("start", Types.MetadataPatch.empty(), inProgress);
    var closed = ingestAction("finish", Types.MetadataPatch.empty(), complete);

    // a metadata-only action (no transition) still applies to the closed case
    var patch = new MetadataPatch(new Document("note", "post-close"), new Document(), List.of());
    ingestAction("annotate", patch, null);
    var run = runRepository.findById(closed.runId()).orElseThrow();
    assertEquals("post-close", run.working().data().get("note"), "working data stays mutable on a closed run");

    // any state change is rejected
    assertThrows(ConflictException.class,
        () -> ingestAction("reopen", Types.MetadataPatch.empty(), inProgress));
  }

  /// An unknown run id is a 404, not a fork into a new case.
  @Test
  void explicitUnknownRunIsRejected() {
    assertThrows(ResourceNotFoundException.class, () -> ingest.openRequest(demo, new ObjectId(), approval()),
        "every write names an explicit run; an unknown id 404s rather than forking a case");
  }

  /// A transitioning event stamps the target step's id and a label snapshot; a non-transitioning
  /// event stamps neither.
  @Test
  void targetStampedWithItsLabelOnlyWhenTransitioning() {
    var created = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.of(1)).getFirst();
    assertEquals(ready, created.transitionTo(), "run_created opened the run on the initial step");
    assertEquals("Ready", created.transitionToLabel());

    var moved = ingestAction("start", Types.MetadataPatch.empty(), inProgress);
    assertEquals(inProgress, moved.transitionTo());
    // ids are opaque, so the label rides along or the timeline reads as bare hex forever
    assertEquals("In Progress", moved.transitionToLabel());

    var note = ingest.ingest(demo, runId, Types.Actor.AGENT, new Payload.Note("hi", false), null);
    assertNull(note.transitionTo(), "a non-transitioning event stamps neither id nor label");
    assertNull(note.transitionToLabel());
  }

  /// Opening a request puts the run into WAITING; answering it clears the wait back to RUNNING.
  @Test
  void waitOpensOnRequestAndClearsOnResponse() {
    var request = ingest.openRequest(demo, runId, approval());
    var waiting = runRepository.findById(runId).orElseThrow();
    assertNotNull(waiting.waitingSince(), "a request opens the wait on a human");
    assertEquals(Run.Status.WAITING, waiting.status());

    answer(request);
    var running = runRepository.findById(runId).orElseThrow();
    assertNull(running.waitingSince(), "answering the open request clears the wait");
    assertEquals(Run.Status.RUNNING, running.status());
  }

  /// A second open request while one is unanswered is a 409; answering frees capacity for the next.
  @Test
  void onlyOneOpenRequestPerRunUntilAnswered() {
    var first = ingest.openRequest(demo, runId, approval());
    assertThrows(ConflictException.class, () -> ingest.openRequest(demo, runId, approval()),
        "a second open request is a 409 until the first is answered");

    answer(first);
    assertDoesNotThrow(() -> ingest.openRequest(demo, runId, approval()),
        "answering frees capacity for a new request");
  }

  /// Answering an already-answered request is a 409.
  @Test
  void answeringAnAlreadyAnsweredGateConflicts() {
    var request = ingest.openRequest(demo, runId, approval());
    answer(request);
    // the in-txn no-open-wait guard — what a concurrent double-answer's retried loser hits
    assertThrows(ConflictException.class, () -> answer(request));
  }

  /// An open request parks the run against agent transitions until the human answer supplies its own.
  @Test
  void openGateBlocksAgentTransitionsUntilAnswered() {
    var request = ingest.openRequest(demo, runId, approval());
    assertThrows(ConflictException.class, () -> ingestAction("sneak past", Types.MetadataPatch.empty(), inProgress),
        "an open request parks the run — the agent cannot move it");

    var decided = new Payload.ApprovalDecided(new Outcome(OutcomeType.APPROVE, null, null), null, null);
    ingest.answerRequest(demo, request, decided, inProgress);
    assertEquals(inProgress, runRepository.findById(runId).orElseThrow().currentStepId(),
        "the human answer still carries its transition");
  }

  /// Resuming a halted run with a surviving open request comes back WAITING, gate still blocking a
  /// second request.
  @Test
  void aHaltedRunResumesBackOntoItsOpenGate() {
    ingest.openRequest(demo, runId, approval());
    runService.stopRun(runId, Run.Status.CANCELLED, "changed my mind", false);

    var resumed = runService.resumeRun(runId, null, Types.Actor.HUMAN);
    assertEquals(Run.Status.WAITING, resumed.status(), "the request outlived the halt, so the run is still gated");
    assertThrows(ConflictException.class, () -> ingest.openRequest(demo, runId, approval()),
        "the surviving gate still blocks a second request");
  }

  /// Resuming with a reason records it as a HUMAN note, the steer the agent reads on its next turn.
  @Test
  void resumingWithAReasonRecordsAHumanNote() {
    runService.stopRun(runId, Run.Status.CANCELLED, "changed my mind", false);

    runService.resumeRun(runId, "skip the metadata checks", Types.Actor.HUMAN);
    var note = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.unlimited()).getLast();
    assertEquals(Types.Actor.HUMAN, note.source());
    assertEquals(new Payload.Note("Run resumed: skip the metadata checks", false), note.payload());
  }

  /// A system stop for an unauthorized connection marks the run for auto-resume; the resume clears the mark and is
  /// recorded as its own source.
  @Test
  void aResumeClearsAutoResume() {
    var stopped = runService.stopRun(runId, Run.Status.CANCELLED, "Waiting for an admin to reconnect gmail", true);
    assertTrue(stopped.autoResume());

    var resumed = runService.resumeRun(runId, "gmail reconnected", Types.Actor.PLATFORM);
    assertFalse(resumed.autoResume());
    var note = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.unlimited()).getLast();
    assertEquals(Types.Actor.PLATFORM, note.source());
  }

  /// Two concurrent distinct-key writes on one run both record and both apply — the retried loser
  /// doesn't drop or duplicate.
  @Test
  void concurrentDistinctWritesOnOneRunBothRecord() {
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      setAgentAuth(tenant); // assertTimeoutPreemptively runs in its own thread

      // two distinct metadata-patching actions race on one run document — the surviving retry
      // (TXN_CONFLICT_RETRY) must land both, never drop or duplicate one
      var pool = Executors.newFixedThreadPool(2);
      var startGate = new CountDownLatch(1);
      Function<String, Callable<Event>> race = key -> () -> {
        setAgentAuth(tenant);
        startGate.await();
        var patch = new MetadataPatch(new Document(key, "v"), new Document(), List.of());
        var working = new WorkingPatch(patch, List.of());
        var payload = new Payload.Action("patch " + key, new Document(), working, OutputPatch.empty(), List.of());
        return ingest.ingest(demo, runId, Types.Actor.AGENT, payload, null);
      };
      var f1 = pool.submit(race.apply("left"));
      var f2 = pool.submit(race.apply("right"));
      startGate.countDown();
      var first = f1.get();
      var second = f2.get();
      pool.shutdown();

      assertNotEquals(first.id(), second.id(), "two distinct writes record two events");
      var actions = eventRepository.findByRunIdOrderByIdAsc(runId, Limit.unlimited()).stream()
          .filter(e -> e.eventType() == Event.EventType.ACTION).count();
      assertEquals(2, actions, "both concurrent writes landed on the log");
      var run = runRepository.findById(runId).orElseThrow();
      assertEquals("v", run.working().data().get("left"), "the losing txn retried and applied its patch");
      assertEquals("v", run.working().data().get("right"));
    });
  }
}
