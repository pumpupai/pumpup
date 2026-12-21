package pumpup.domain.run;

import module java.base;

import org.bson.types.ObjectId;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.data.mongodb.core.MongoTemplate;

import pumpup.BaseIntegrationTest;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.common.auth.Role;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Run.Origin;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): run lifecycle — explicit named create (audited
/// `run_created`), search, and hard delete cascading events. Checklist materialisation is `ChecklistIngestTest`'s.
/// Names are immutable — there is no rename.
class RunCrudTest extends BaseIntegrationTest {

  @Autowired
  RunService runService;
  @Autowired
  HitlSearchService searchService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  ProjectService projectService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  MongoTemplate mongoTemplate;

  private Agent agent;

  /// Leaves a tenant with an authenticated project owner and a fresh agent in that project ready for each test.
  @BeforeEach
  void setUp() {
    var tenant = mkTenant("org_test", "Test Org");
    setUserAuth(mkUser(tenant, "owner"), Role.MEMBER);
    var project = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
    agent = agentRepository.insert(Agent.create(project.id(), "Demo"));
  }

  /// Creating a run opens it on the agent's initial step with its input and nothing in working or output,
  /// and audits a single `run_created` event carrying the name and the same input.
  @Test
  void createRunKeepsTheInputAndRecordsItOnTheRunCreatedEvent() {
    var input = new RunData(new Document("claim", "C-1029"), List.of(), "Check this claim against the policy");
    var run = runService.createRun(agent, "Claim C-1029", input, new Origin.ManualOrigin());

    assertEquals("Claim C-1029", run.name());
    assertEquals(agent.steps().initialStepId(), run.currentStepId(), "opens in the agent's initial state");
    assertEquals(input, run.input(), "the input is on the run as given");
    assertTrue(run.working().data().isEmpty(), "input does not seed working data");
    assertEquals(RunData.empty(), run.output(), "nothing is published at creation");
    assertEquals(new Origin.ManualOrigin(), runRepository.findByIdThrow(run.id()).origin(),
        "trigger provenance persisted");

    var events = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited());
    assertEquals(1, events.size());
    var created = events.getFirst();
    assertEquals(EventType.RUN_CREATED, created.eventType());
    if (created.payload() instanceof Payload.RunCreated(var initial, var name, var eventInput)) {
      assertEquals(agent.steps().initialStepId(), initial);
      assertEquals("Claim C-1029", name, "the name is audited on the event");
      assertEquals(input, eventInput, "the input is audited on the event");
    } else {
      fail("payload is not a typed RunCreated");
    }
  }

  /// Project, agent, status and name-substring filters each narrow `searchRuns` and compose together.
  @Test
  void searchComposesOptionalFilters() {
    var claim = runService.createRun(agent, "Claim C-1029", RunData.empty(), new Origin.ManualOrigin());
    runService.createRun(agent, "Refund R-7", RunData.empty(), new Origin.ManualOrigin());

    assertEquals(2, searchService.searchRuns(null, agent.id(), Run.Status.RUNNING, null, null).size(),
        "agent + status filters compose");
    assertEquals(List.of(claim.id()),
        searchService.searchRuns(null, agent.id(), Run.Status.RUNNING, "claim", null).stream().map(Run::id).toList(),
        "name substring is case-insensitive and composes with the rest");
    assertEquals(2, searchService.searchRuns(agent.projectId(), null, null, null, null).size(),
        "a run carries its agent's project, and the project filter finds it");
    assertTrue(searchService.searchRuns(null, null, Run.Status.DONE, null, null).isEmpty(),
        "no filter match → empty");
  }

  /// The parent filter and the child count take the runs a run started itself, not the runs those started.
  @Test
  void parentFilterFindsDirectChildrenOnly() {
    var parent = runService.createRun(agent, "Parent", RunData.empty(), new Origin.ManualOrigin());
    var toParent = new Run.Parent(parent.id(), agent.id());
    var child = runService.createRun(agent, "Child", RunData.empty(), new Origin.AgentOrigin(List.of(toParent)));
    var toChild = new Run.Parent(child.id(), agent.id());
    runService.createRun(agent, "Grandchild", RunData.empty(), new Origin.AgentOrigin(List.of(toChild, toParent)));

    assertEquals(List.of(child.id()),
        searchService.searchRuns(null, null, null, null, parent.id()).stream().map(Run::id).toList());
    assertEquals(1, searchService.countChildRuns(parent.id()));
    assertEquals(0, searchService.countChildRuns(new ObjectId()), "a run that started nothing has none");
  }

  /// Deleting a run cascades to delete its events.
  @Test
  void deleteRunCascadesItsEvents() {
    var run = runService.createRun(agent, "Doomed", RunData.empty(), new Origin.ManualOrigin());

    runService.deleteRun(run.id());

    assertTrue(runRepository.findById(run.id()).isEmpty());
    assertTrue(eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).isEmpty(),
        "the run's events cascade");
  }
}
