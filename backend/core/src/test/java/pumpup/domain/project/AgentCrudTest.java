package pumpup.domain.project;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;

import jakarta.validation.ConstraintViolationException;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.hitl.EventIngestService;
import pumpup.domain.common.Types;
import pumpup.domain.run.*;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.infra.auth.AuthUtils;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): agent lifecycle — create (default graph,
/// case-insensitive name uniqueness within its project), rename, and the edit-safety rules that keep a
/// steps change from stranding live runs.
class AgentCrudTest extends BaseIntegrationTest {

  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventIngestService ingest;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  ProjectRepository projectRepository;

  private Project project;

  /// Leaves an authenticated agent tenant with one project ready for each test.
  @BeforeEach
  void setUp() {
    var tenant = authAsAgent();
    project = projectRepository
        .insert(Project.create("Ops", Project.DEFAULT_ICON, AuthUtils.getPrincipal().userId()));
  }

  /// An agent in the test project with the default graph and no instructions, metadata or files.
  private Agent createAgent(String name) {
    return agentService.createAgent(project.id(), name, "", Steps.mkDefault(), new Document(), List.of());
  }

  /// An agent-owned step with no instructions; the group derives from terminality so fixtures stay valid.
  private static Step step(String id, String label, String... exitIds) {
    var group = exitIds.length == 0 ? StepGroup.COMPLETE : StepGroup.IN_PROGRESS;
    return new Step(id, label, Types.Actor.AGENT, group, new LinkedHashSet<>(List.of(exitIds)), "", List.of());
  }

  /// Create an explicit run on the agent and ingest one note on it (so the agent has a run + events).
  private void seedRunAndEvent(Agent agent) {
    var run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    ingest.ingest(agent, run.id(), Types.Actor.AGENT, new Payload.Note("seed", false), null);
  }

  /// Creating an agent stores the whole design — instructions, graph, metadata and files — in one write at
  /// version 1.
  @Test
  void createStoresTheWholeDesignAtVersionOne() {
    var upload = seedUpload(AuthUtils.currentTenantId());
    var files = List.of(new Attachment(upload.id(), "fetch.py"));
    var steps = twoStepGraph();
    var agent = agentService.createAgent(project.id(), " Claims Refund v1 ", "Refund it.", steps,
        new Document("region", "EU"), files);

    assertEquals("Claims Refund v1", agent.name());
    assertEquals("Refund it.", agent.instructions());
    assertEquals(steps, agent.steps());
    assertEquals("EU", agent.metadata().getString("region"));
    assertEquals(files, agent.files());
    assertEquals(project.id(), agent.projectId());
    assertEquals(1, agent.version());
  }

  /// The metadata's `env` object becomes text env vars; a bad name or a nested value is refused on create and on
  /// update, and the refused update leaves the agent as it was.
  @Test
  void envMetadataIsCheckedOnEveryWrite() {
    var env = new Document("VAT_RATE", 0.2).append("DRY_RUN", true).append("SITE", "3");
    assertEquals(Map.of("VAT_RATE", "0.2", "DRY_RUN", "true", "SITE", "3"),
        ContextService.mkEnv(new Document("env", env)));

    var badName = new Document("env", new Document("my var", "x"));
    assertThrows(ValidationException.class,
        () -> agentService.createAgent(project.id(), "Bad", "", Steps.mkDefault(), badName, List.of()));
    var agent = createAgent("Claims");
    var nested = new MetadataPatch(new Document("env", new Document("REGIONS", List.of("EU"))), new Document(),
        List.of());
    assertThrows(ValidationException.class, () -> agentService.updateMetadata(agent.id(), nested));
    assertEquals(1, agentRepository.findById(agent.id()).orElseThrow().version());
  }

  /// Names are case-insensitive unique within a project (the unique index refuses the write), so another project can
  /// reuse one; update renames and sets instructions, and re-casing its own name is not a conflict.
  @Test
  void updateRenamesAndSetsInstructionsButRefusesATakenName() {
    var agent = createAgent("Claims Refund v1");
    createAgent("Incidents");
    assertThrows(DuplicateKeyException.class, () -> createAgent("CLAIMS refund V1"),
        "names are case-insensitive unique within the project");
    var principal = AuthUtils.getPrincipal();
    var other = projectRepository
        .insert(Project.create("Finance", Project.DEFAULT_ICON, principal.userId()));
    var reused = agentService.createAgent(other.id(), "Claims Refund v1", "", Steps.mkDefault(),
        new Document(), List.of());
    assertEquals(other.id(), reused.projectId(), "another project can hold the same agent name");

    var updated = agentService.updateAgent(agent.id(), "Claims Refund (EU)", "Refund under EU rules.",
        List.of(), List.of());
    assertEquals("Claims Refund (EU)", updated.name());
    assertEquals("Refund under EU rules.", updated.instructions());

    assertThrows(DuplicateKeyException.class,
        () -> agentService.updateAgent(agent.id(), "INCIDENTS", "", List.of(), List.of()),
        "a rename onto another agent's name in the project (any case) conflicts");
    assertEquals("CLAIMS refund (eu)",
        agentService.updateAgent(agent.id(), "CLAIMS refund (eu)", "", List.of(), List.of()).name(),
        "re-casing its own name is not a conflict");
  }

  /// Version bumps on every definition write (rename, steps, metadata, files).
  @Test
  void versionTracksDefinitionWritesOnly() {
    var agent = createAgent("Claims");
    assertEquals(1, agent.version());

    assertEquals(2,
        agentService.updateAgent(agent.id(), "Claims EU", "do the thing", List.of(), List.of()).version());
    var edited = agentService.updateSteps(agent.id(), twoStepGraph(), Map.of());
    assertEquals(3, edited.version(), "a steps write invalidates the agent's cached context");

    var patch = new MetadataPatch(new org.bson.Document("region", "EU"), new org.bson.Document(), List.of());
    assertEquals(4, agentService.updateMetadata(agent.id(), patch).version());

    var upload = seedUpload(AuthUtils.currentTenantId());
    assertEquals(5, agentService.attachFiles(agent.id(), List.of(new Attachment(upload.id(), "f"))).version());
    assertEquals(6, agentService.detachFile(agent.id(), upload.id()).version());
  }

  /// A graph unrelated to the default one — every default step id disappears.
  private static Steps twoStepGraph() {
    var ids = Steps.mkStepIds(2);
    return new Steps(ids.getFirst(),
        List.of(step(ids.getFirst(), "Triage", ids.getLast()), step(ids.getLast(), "Done")));
  }

  /// A remap moves a stranded run onto its replacement step and records the move as a PLATFORM-sourced action.
  @Test
  void stepsEditMovesStrandedRunsAndRecordsEachMove() {
    var agent = createAgent("Claims");
    var run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    var wasOn = agent.steps().initialStepId();
    var replacement = twoStepGraph();
    var triage = replacement.stepOf(replacement.initialStepId());

    agentService.updateSteps(agent.id(), replacement, Map.of(wasOn, triage.id()));

    var moved = runRepository.findByIdThrow(run.id());
    assertEquals(triage.id(), moved.currentStepId(), "the run moved");
    assertEquals(Run.Status.RUNNING, moved.status(), "a non-terminal destination leaves it live");
    var move = eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).stream()
        .filter(e -> e.eventType() == Event.EventType.ACTION).findFirst().orElseThrow();
    assertEquals(Types.Actor.PLATFORM, move.source(), "an administrative move, not agent work");
    assertEquals(triage.id(), move.transitionTo());
    assertEquals("Triage", move.transitionToLabel());
    assertTrue(move.payload() instanceof Payload.Action a && a.description().contains("Ready"),
        "the step the run left is named in the description — its id is gone from the graph");
  }

  /// Remapping a stranded run onto a terminal step closes it DONE through the normal `run_stopped` path — onto a
  /// FAILED-group step, with the stop reason and stop event carrying the failing step as the business outcome.
  @Test
  void aTerminalRemapTargetClosesTheRunWithItsOutcomeRecorded() {
    var agent = createAgent("Claims");
    var run = runService.createRun(agent, "Doomed case", RunData.empty(), new Origin.ManualOrigin());
    var wasOn = agent.steps().initialStepId();
    var ids = Steps.mkStepIds(2);
    var abandoned = new Step(ids.getLast(), "Abandoned", Types.Actor.AGENT, StepGroup.FAILED, new LinkedHashSet<>(), "",
        List.of());
    var replacement = new Steps(ids.getFirst(), List.of(step(ids.getFirst(), "Triage", ids.getLast()), abandoned));

    agentService.updateSteps(agent.id(), replacement, Map.of(wasOn, abandoned.id()));

    var closed = runRepository.findByIdThrow(run.id());
    assertEquals(abandoned.id(), closed.currentStepId());
    assertEquals(Run.Status.DONE, closed.status(), "status is the execution axis — the run finished");
    assertNull(closed.waitingSince());
    assertEquals("Run ended on failure step: Abandoned", closed.stopReason());
    assertTrue(eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).stream()
        .anyMatch(e -> e.payload() instanceof Payload.RunStopped(var status, var stepId, var group, _)
            && status == Run.Status.DONE && abandoned.id().equals(stepId) && group == StepGroup.FAILED),
        "the stop event stamps the closing step and its FAILED group — the business outcome");
  }

  /// A steps edit that would strand a run — its step deleted, or left with no exits — is refused
  /// with a 409 naming the step and how many runs sit on it.
  @Test
  void stepsEditThatStrandsARunWithoutARemapIsRefused() {
    var agent = createAgent("Claims");
    runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    var wasOn = agent.steps().initialStepId();

    var dropped = twoStepGraph();
    var deleted = assertThrows(ConflictException.class,
        () -> agentService.updateSteps(agent.id(), dropped, Map.of()));
    assertTrue(deleted.getMessage().contains("Ready") && deleted.getMessage().contains("1 run(s)"),
        "the message names the step and how many runs sit on it");

    var deadEnd = new Steps(wasOn, List.of(step(wasOn, "Ready")));
    assertThrows(ConflictException.class, () -> agentService.updateSteps(agent.id(), deadEnd, Map.of()),
        "the run's step survives the edit but loses its exits, which strands it just as squarely");

    assertEquals(1, agentRepository.findByIdThrow(agent.id()).version(), "a refused edit writes nothing");
  }

  /// An edit that keeps a run's current step id intact — rename, added exit — needs no remap and
  /// records nothing on the run.
  @Test
  void stepsEditLeavesUnaffectedRunsAlone() {
    var agent = createAgent("Claims");
    var run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    var wasOn = agent.steps().initialStepId();
    var complete = agent.steps().findStepByLabel("Complete").orElseThrow().id();

    // rename the run's step and add an exit — same ids, so nothing is stranded
    var renamed = new Steps(wasOn, List.of(
        step(wasOn, "Awaiting supervisor approval", complete),
        step(complete, "Complete")));
    agentService.updateSteps(agent.id(), renamed, Map.of());

    assertEquals(wasOn, runRepository.findByIdThrow(run.id()).currentStepId(), "opaque ids make a rename invisible");
    assertEquals(0, eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).stream()
        .filter(e -> e.eventType() == Event.EventType.ACTION).count(), "nothing moved, so nothing is recorded");
  }

  /// A remap target must resolve in the replacement graph, or the edit is a validation error.
  @Test
  void remapTargetMustBeDeclaredInTheReplacementGraph() {
    var agent = createAgent("Claims");
    runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    var wasOn = agent.steps().initialStepId();

    assertThrows(ValidationException.class,
        () -> agentService.updateSteps(agent.id(), twoStepGraph(), Map.of(wasOn, "nope")));
  }

  /// A structurally invalid graph (undeclared initial step) is rejected by the `@AssertTrue` on save
  /// — no service-side structural check is needed — and the write rolls back; so is a sound graph whose step
  /// ids fall outside the minted 4-char-hex shape.
  @Test
  void aStructurallyBrokenGraphOrABadStepIdIsRejectedOnTheWrite() {
    var agent = createAgent("Claims");
    var orphanInitial = new Steps("aaaa", List.of(step("bbbb", "B")));
    var badId = new Steps("NOT-HEX", List.of(step("NOT-HEX", "Triage", "ALSO-BAD"), step("ALSO-BAD", "Done")));

    assertThrows(ConstraintViolationException.class,
        () -> agentService.updateSteps(agent.id(), orphanInitial, Map.of()),
        "ValidatingEntityCallback runs @AssertTrue on every save, so no service-side call is needed");
    assertThrows(ConstraintViolationException.class,
        () -> agentService.updateSteps(agent.id(), badId, Map.of()),
        "structurally sound — it's the client-minted id shape that's rejected");

    assertEquals(1, agentRepository.findByIdThrow(agent.id()).version(), "the txn rolled back");
  }

  /// A run's new tools append, sorted, after the tools another run added since this one loaded the agent, and a name
  /// the list has is not added twice; the version does not move.
  @Test
  void addNewMcpToolsAppendsToAConcurrentEdit() {
    var loaded = createAgent("Claims");
    agentService.addNewMcpTools(loaded, List.of("linear_search", "gmail_send"));

    agentService.addNewMcpTools(loaded, List.of("notion_page", "gmail_send", "gmail_find"));

    var saved = agentRepository.findByIdThrow(loaded.id());
    assertEquals(List.of("gmail_send", "linear_search", "gmail_find", "notion_page"), List.copyOf(saved.mcpTools()));
    assertEquals(1, saved.version());
  }

  /// Deleting an agent cascades to delete its runs and events.
  @Test
  void deleteCascadesRunsAndEvents() {
    var agent = createAgent("Claims");
    seedRunAndEvent(agent);
    assertFalse(eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).isEmpty());

    agentService.deleteAgent(agent.id());

    assertTrue(agentRepository.findById(agent.id()).isEmpty());
    assertTrue(runRepository.findByAgentId(agent.id()).isEmpty(), "runs cascade");
    assertTrue(eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).isEmpty(), "events cascade");
  }
}
