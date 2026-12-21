package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.ChecklistTick;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real Mongo) for checklist ticks inside the ingest
/// transaction: a check stamps who/when off the app clock and is one-way (a repeat keeps the first
/// stamp), a step's list materialises on entry, a bad tick rejects and rolls the whole action back,
/// and the checklist never blocks a transition.
class ChecklistIngestTest extends BaseIntegrationTest {

  @Autowired
  EventIngestService ingest;
  @Autowired
  AgentService agentService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunService runService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  Clock clock;

  private Agent demo;
  private ObjectId runId;
  private String readyId;
  private String inProgressId;

  /// Tenant, a demo agent with a checklist item on Ready and one on In Progress, and a fresh run
  /// on it, entered on Ready.
  @BeforeEach
  void setUp() {
    var tenant = authAsAgent();
    var created = agentRepository.insert(Agent.create(new ObjectId(), "Demo"));
    var steps = withChecklists(created.steps(), List.of("Verify identity"), List.of("Kickoff sync"));
    demo = agentService.updateSteps(created.id(), steps, Map.of());
    readyId = demo.steps().initialStepId();
    inProgressId = demo.steps().findStepByLabel("In Progress").orElseThrow().id();
    runId = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// The default graph with the given checklists on Ready and In Progress.
  private static Steps withChecklists(Steps steps, List<String> ready, List<String> inProgress) {
    var edited = steps.steps().stream().map(s -> switch (s.label()) {
      case "Ready" -> withList(s, ready);
      case "In Progress" -> withList(s, inProgress);
      default -> s;
    }).toList();
    return new Steps(steps.initialStepId(), edited);
  }

  /// `s` with its checklist replaced.
  private static Step withList(Step s, List<String> checklist) {
    return new Step(s.id(), s.label(), s.owner(), s.group(), s.exitIds(), s.instructions(), checklist);
  }

  /// Ingest an `action` from `source` carrying the given ticks, optionally transitioning.
  private void ingestTicks(List<ChecklistTick> ticks, Types.Actor source, @Nullable String transitionsTo) {
    var payload = new Payload.Action("did", new Document(), WorkingPatch.empty(), OutputPatch.empty(), ticks);
    ingest.ingest(demo, runId, source, payload, transitionsTo);
  }

  /// A checklist tick stamps who and when off the app clock; a repeat of the same tick keeps the
  /// first stamp.
  @Test
  void aTickStampsWhoAndWhenAndARepeatKeepsTheFirstStamp() {
    ingestTicks(List.of(new ChecklistTick(readyId, 0)), Types.Actor.AGENT, null);
    var ticked = runRepository.findByIdThrow(runId).checklist().get(readyId).getFirst();
    assertTrue(ticked.checked());
    assertEquals(Types.Actor.AGENT, ticked.checkedBy(), "the ticking event's source is the who");
    assertEquals(clock.instant(), ticked.checkedAt(), "stamped off the app clock");

    ingestTicks(List.of(new ChecklistTick(readyId, 0)), Types.Actor.HUMAN, null);
    assertEquals(Types.Actor.AGENT,
        runRepository.findByIdThrow(runId).checklist().get(readyId).getFirst().checkedBy(),
        "checking is one-way — a repeat tick keeps the first stamp");
  }

  /// A step's checklist materialises on entry, before the same action's ticks apply, as a snapshot that template
  /// edits don't re-sync; a not-yet-entered step's list can't be ticked.
  @Test
  void aStepsChecklistMaterialisesOnEntryAndCanBeTickedInTheSameAction() {
    var created = runRepository.findByIdThrow(runId);
    assertEquals(Set.of(readyId), created.checklist().keySet(),
        "only the entered (initial) step is materialised at creation");
    var item = created.checklist().get(readyId).getFirst();
    assertEquals("Verify identity", item.label());
    assertFalse(item.checked());
    assertThrows(ValidationException.class,
        () -> ingestTicks(List.of(new ChecklistTick(inProgressId, 0)), Types.Actor.AGENT, null),
        "a not-yet-entered step's list can't be ticked");

    ingestTicks(List.of(new ChecklistTick(inProgressId, 0)), Types.Actor.AGENT, inProgressId);
    var run = runRepository.findByIdThrow(runId);
    assertEquals(Set.of(readyId, inProgressId), run.checklist().keySet(),
        "entry materialises the step's list — before the same action's ticks apply");
    assertTrue(run.checklist().get(inProgressId).getFirst().checked());

    var edited = withChecklists(demo.steps(), List.of("Different"), List.of());
    agentService.updateSteps(demo.id(), edited, Map.of());
    assertEquals("Verify identity", runRepository.findByIdThrow(runId).checklist().get(readyId).getFirst().label(),
        "an entered entry is a snapshot; template edits don't re-sync it");
  }

  /// One bad tick in an action rolls the whole action back, including its good tick and its
  /// working-data patch.
  @Test
  void aBadTickRejectsAndRollsBackTheWholeAction() {
    var payload = new Payload.Action("did", new Document(),
        new WorkingPatch(new MetadataPatch(new Document("k", "v"), new Document(), List.of()), List.of()),
        OutputPatch.empty(), List.of(new ChecklistTick(readyId, 0), new ChecklistTick(readyId, 5)));
    assertThrows(ValidationException.class,
        () -> ingest.ingest(demo, runId, Types.Actor.AGENT, payload, null));

    var run = runRepository.findByIdThrow(runId);
    assertFalse(run.checklist().get(readyId).getFirst().checked(), "the good tick rolled back with the event");
    assertNull(run.working().data().get("k"), "the action's working-data patch rolled back too");
  }

  /// An unchecked checklist item never blocks a transition — advisory v1 doesn't enforce it.
  @Test
  void anUncheckedListNeverBlocksATransition() {
    ingestTicks(List.of(), Types.Actor.AGENT, inProgressId);
    assertEquals(inProgressId, runRepository.findByIdThrow(runId).currentStepId(),
        "advisory v1: transitions never consult the checklist");
  }
}
