package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.core.hitl.EventIngestService.ChildStart;
import pumpup.domain.auth.Tenant;
import pumpup.domain.run.Event.ChildResult;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.common.Types;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/// Integration test for `EventIngestService.startChildRuns`: the parent and child link, the one call event on the
/// parent, the one billing check, and the depth and recursion refusals; and for a call that waits, when each
/// strategy ends the wait, the cancels it makes, and the cancel of a waiting run.
class ChildRunsTest extends BaseIntegrationTest {

  @Autowired
  EventIngestService ingest;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  RunService runService;
  @Autowired
  AgentService agentService;
  @Autowired
  RunJoinService runJoinService;
  @Autowired
  RunLoopService runLoopService;

  private Tenant tenant;
  private ObjectId projectId;
  private Agent search;
  private Agent assess;

  /// Two agents of one project: `search` is the caller's, `assess` the target.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    projectId = new ObjectId();
    search = agentRepository.insert(Agent.create(projectId, "Search"));
    assess = agentRepository.insert(Agent.create(projectId, "Assess"));
  }

  /// Two inputs start two children that carry the caller as their parent; the caller records the call
  /// once, and billing is asked once.
  @Test
  void childrenCarryTheParentAndTheCallerRecordsOneCall() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var input = new RunData(new Document("listing", 1), List.of(), "Assess this listing");
    var starts = List.of(new ChildStart("Listing 1", input), new ChildStart("Listing 2", RunData.empty()));

    var children = ingest.startChildRuns(search, caller, assess, starts, null);

    assertEquals(List.of("Listing 1", "Listing 2"), children.stream().map(Run::name).toList());
    var parents = List.of(new Run.Parent(caller.id(), search.id()));
    children.forEach(child -> {
      var saved = runRepository.findByIdThrow(child.id());
      assertEquals(new Origin.AgentOrigin(parents), saved.origin());
      assertEquals(assess.id(), saved.agentId());
    });
    assertEquals(input, runRepository.findByIdThrow(children.getFirst().id()).input());

    var calls = eventRepository.findByRunIdAndEventTypeIn(caller.id(), Set.of(EventType.RUNS_STARTED));
    var runIds = children.stream().map(Run::id).toList();
    assertEquals(List.of(new Payload.RunsStarted(assess.id(), "Assess", runIds, null)),
        calls.stream().map(e -> e.payload()).toList());
    verify(billingOperations, times(1)).assertCanStartRun();
  }

  /// A child's own call puts it in front of its parents: the stack is nearest first.
  @Test
  void aGrandchildCarriesTheWholeStackNearestFirst() {
    var report = agentRepository.insert(Agent.create(projectId, "Report"));
    var top = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var child = ingest.startChildRuns(search, top, assess, List.of(new ChildStart("Listing", RunData.empty())), null)
        .getFirst();

    var grandchild = ingest
        .startChildRuns(assess, child, report, List.of(new ChildStart("Report", RunData.empty())), null)
        .getFirst();

    var stack = List.of(new Run.Parent(child.id(), assess.id()), new Run.Parent(top.id(), search.id()));
    assertEquals(stack, runRepository.findByIdThrow(grandchild.id()).origin().parents());
  }

  /// A run three levels below the first run cannot start runs; a run two levels below can.
  @Test
  void aCallFromLevelThreeIsRefused() {
    var above = Stream.generate(() -> new Run.Parent(new ObjectId(), new ObjectId())).limit(3).toList();
    var level2 = runService.createRun(search, "Level 2", RunData.empty(), new Origin.AgentOrigin(above.subList(0, 2)));
    var level3 = runService.createRun(search, "Level 3", RunData.empty(), new Origin.AgentOrigin(above));
    var starts = List.of(new ChildStart("Listing", RunData.empty()));

    assertEquals(1, ingest.startChildRuns(search, level2, assess, starts, null).size());
    assertThrows(ConflictException.class, () -> ingest.startChildRuns(search, level3, assess, starts, null));

    assertEquals(1, runRepository.findByAgentId(assess.id()).size(), "the refused call started nothing");
    assertTrue(eventRepository.findByRunIdAndEventTypeIn(level3.id(), Set.of(EventType.RUNS_STARTED)).isEmpty());
  }

  /// A call to the caller's own agent, or to the agent of a run above the caller, is refused.
  @Test
  void aCallBackIntoTheCallersChainIsRefused() {
    var top = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var starts = List.of(new ChildStart("Again", RunData.empty()));
    var child = ingest.startChildRuns(search, top, assess, starts, null).getFirst();

    assertThrows(ConflictException.class, () -> ingest.startChildRuns(search, top, search, starts, null), "own agent");
    assertThrows(ConflictException.class, () -> ingest.startChildRuns(assess, child, search, starts, null),
        "the agent of the run above");

    assertEquals(1, runRepository.findByAgentId(search.id()).size(), "only the top run");
  }

  /// ALL ends the wait only when the last run stops, and reports a failure with the rest.
  @Test
  void allJoinsWhenTheLastRunStopsWithTheFailureInTheResults() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var children = ingest.startChildRuns(search, caller, assess, mkStarts(2), Run.JoinStrategy.ALL);

    ingest.stopRun(children.get(0).id(), Run.Status.ERROR, "broke");
    runJoinService.checkJoin(caller.id());
    assertTrue(runRepository.findByIdThrow(caller.id()).waitsForRuns(), "one run is still live");
    moveToStep(children.get(1), "Complete");

    var joined = awaitJoined(caller.id());
    var results = mkResultsById(joined);
    assertEquals(Run.Status.ERROR, results.get(children.get(0).id()).status());
    assertEquals("broke", results.get(children.get(0).id()).stopReason());
    assertEquals(Run.Status.DONE, results.get(children.get(1).id()).status());
    assertEquals(StepGroup.COMPLETE, results.get(children.get(1).id()).group());
    assertFalse(runRepository.findByIdThrow(caller.id()).waitsForRuns());
  }

  /// ALL_SUCCESSFUL ends the wait at the first failure and cancels the live rest.
  @Test
  void allSuccessfulJoinsAtTheFirstFailureAndCancelsTheRest() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var children = ingest.startChildRuns(search, caller, assess, mkStarts(3), Run.JoinStrategy.ALL_SUCCESSFUL);

    ingest.stopRun(children.get(0).id(), Run.Status.ERROR, "broke");

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Run.Status.ERROR, results.get(children.get(0).id()).status());
    for (var live : children.subList(1, 3)) {
      assertEquals(Run.Status.CANCELLED, results.get(live.id()).status());
      assertEquals(RunJoinService.WAIT_ENDED, results.get(live.id()).stopReason());
      assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(live.id()).status());
    }
  }

  /// ANY_SUCCESSFUL ends the wait at the first success and cancels the live rest.
  @Test
  void anySuccessfulJoinsAtTheFirstSuccessAndCancelsTheRest() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var children = ingest.startChildRuns(search, caller, assess, mkStarts(2), Run.JoinStrategy.ANY_SUCCESSFUL);

    moveToStep(children.get(0), "Complete");

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Run.Status.DONE, results.get(children.get(0).id()).status());
    assertEquals(Run.Status.CANCELLED, results.get(children.get(1).id()).status());
    assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(children.get(1).id()).status());
  }

  /// ANY_SUCCESSFUL with no success waits for every run, and reports each failure; DONE on a FAILED step is one.
  @Test
  void anySuccessfulWithNoSuccessJoinsWhenAllFail() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var children = ingest.startChildRuns(search, caller, assess, mkStarts(2), Run.JoinStrategy.ANY_SUCCESSFUL);

    ingest.stopRun(children.get(0).id(), Run.Status.ERROR, "broke");
    runJoinService.checkJoin(caller.id());
    assertTrue(runRepository.findByIdThrow(caller.id()).waitsForRuns(), "one run may still succeed");
    moveToStep(children.get(1), "Error");

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Run.Status.ERROR, results.get(children.get(0).id()).status());
    assertEquals(Run.Status.DONE, results.get(children.get(1).id()).status());
    assertEquals(StepGroup.FAILED, results.get(children.get(1).id()).group());
  }

  /// Deleting the last live run ends the wait, and the deleted run drops out of the results.
  @Test
  void deletingTheLastLiveRunEndsTheWaitWithoutIt() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var children = ingest.startChildRuns(search, caller, assess, mkStarts(2), Run.JoinStrategy.ALL);
    ingest.stopRun(children.get(0).id(), Run.Status.ERROR, "broke");

    runService.deleteRun(children.get(1).id());

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Set.of(children.get(0).id()), results.keySet());
  }

  /// Deleting the agent of the waited runs deletes them, and the wait ends with no results.
  @Test
  void deletingTheAgentOfTheWaitedRunsEndsTheWait() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    ingest.startChildRuns(search, caller, assess, mkStarts(2), Run.JoinStrategy.ALL);

    agentService.deleteAgent(assess.id());

    assertTrue(awaitJoined(caller.id()).results().isEmpty());
  }

  /// Cancelling a waiting run cancels the runs it waits for, and theirs in turn; a run started without a wait goes
  /// on.
  @Test
  void cancellingAWaitingRunCancelsItsWaitedRunsAndTheirs() {
    var report = agentRepository.insert(Agent.create(projectId, "Report"));
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var free = ingest.startChildRuns(search, caller, assess, mkStarts(1), null).getFirst();
    var child = ingest.startChildRuns(search, caller, assess, mkStarts(1), Run.JoinStrategy.ALL).getFirst();
    var grandchild = ingest.startChildRuns(assess, child, report, mkStarts(1), Run.JoinStrategy.ALL).getFirst();

    runLoopService.cancelRun(caller.id(), "not needed");

    assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(child.id()).status());
    assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(grandchild.id()).status());
    assertEquals(Run.Status.RUNNING, runRepository.findByIdThrow(free.id()).status());
  }

  /// Deleting a waiting run cancels the live runs it waits for.
  @Test
  void deletingAWaitingRunCancelsItsWaitedRuns() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var child = ingest.startChildRuns(search, caller, assess, mkStarts(1), Run.JoinStrategy.ALL).getFirst();

    runService.deleteRun(caller.id());

    // the cancel runs on an async listener thread
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (runRepository.findByIdThrow(child.id()).status() != Run.Status.CANCELLED)
        Thread.sleep(25);
    });
  }

  /// A run that already waits cannot start more runs, so a retried turn starts nothing.
  @Test
  void aWaitingRunCannotStartMoreRuns() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    ingest.startChildRuns(search, caller, assess, mkStarts(1), Run.JoinStrategy.ALL);
    var waiting = runRepository.findByIdThrow(caller.id());

    assertThrows(ConflictException.class,
        () -> ingest.startChildRuns(search, waiting, assess, mkStarts(1), Run.JoinStrategy.ALL));

    assertEquals(1, runRepository.findByAgentId(assess.id()).size(), "the refused call started nothing");
  }

  /// A run that stopped before its caller's join opened still ends the wait: the opening checks it.
  @Test
  void aRunThatStoppedBeforeTheJoinOpenedStillJoins() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var origin = new Origin.AgentOrigin(List.of(new Run.Parent(caller.id(), search.id())));
    var child = runService.createRun(assess, "Early", RunData.empty(), origin);
    ingest.stopRun(child.id(), Run.Status.ERROR, "broke early");

    var started = new Payload.RunsStarted(assess.id(), "Assess", List.of(child.id()), Run.JoinStrategy.ALL);
    runService.openJoin(search, caller.id(), started);

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Run.Status.ERROR, results.get(child.id()).status());
  }

  /// The boot check ends a wait whose runs all stopped while no listener ran.
  @Test
  void theBootCheckJoinsAReadyRunWhoseListenerNeverRan() {
    var caller = runService.createRun(search, "Hunt", RunData.empty(), new Origin.ManualOrigin());
    var origin = new Origin.AgentOrigin(List.of(new Run.Parent(caller.id(), search.id())));
    var child = runService.createRun(assess, "Lost", RunData.empty(), origin);
    // saved directly: no run_stopped or runs_started event, so no listener checks the join
    runRepository.save(runRepository.findByIdThrow(child.id()).withStatus(Run.Status.ERROR));
    var join = new Run.Join(new ObjectId(), assess.id(), Run.JoinStrategy.ALL, List.of(child.id()));
    runRepository.save(runRepository.findByIdThrow(caller.id()).withJoin(join));

    runJoinService.checkOpenJoins();
    // the check clears the principal it set on this thread
    setAgentAuth(tenant);

    var results = mkResultsById(awaitJoined(caller.id()));
    assertEquals(Run.Status.ERROR, results.get(child.id()).status());
    assertFalse(runRepository.findByIdThrow(caller.id()).waitsForRuns());
  }

  /// `n` child starts with empty input.
  private static List<ChildStart> mkStarts(int n) {
    return IntStream.rangeClosed(1, n).mapToObj(i -> new ChildStart("Listing %d".formatted(i), RunData.empty()))
        .toList();
  }

  /// Move `child` from Ready through In Progress to the terminal step `label`, which closes it DONE.
  private void moveToStep(Run child, String label) {
    var inProgress = assess.steps().findStepByLabel("In Progress").orElseThrow();
    var target = assess.steps().findStepByLabel(label).orElseThrow();
    for (var step : List.of(inProgress, target))
      ingest.ingest(assess, child.id(), Types.Actor.AGENT,
          new Payload.Action("moved", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()),
          step.id());
  }

  /// Poll until the run's wait ends: the join runs on an async listener thread.
  private Payload.RunsJoined awaitJoined(ObjectId runId) {
    return assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (true) {
        var joined = eventRepository.findByRunIdAndEventTypeIn(runId, Set.of(EventType.RUNS_JOINED));
        if (!joined.isEmpty())
          return (Payload.RunsJoined) joined.getFirst().payload();
        Thread.sleep(25);
      }
    });
  }

  /// The join's results by run id.
  private static Map<ObjectId, ChildResult> mkResultsById(Payload.RunsJoined joined) {
    return joined.results().stream().collect(Collectors.toMap(ChildResult::runId, r -> r));
  }
}
