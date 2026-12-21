package pumpup.domain.run;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import pumpup.BaseIntegrationTest;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.common.auth.Role;
import pumpup.core.hitl.EventIngestService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Run.Origin;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): the general event search — optional filters compose,
/// `_id` desc ordering, offset pagination with an unpaginated total, and automatic tenant scoping on find + count.
class EventSearchTest extends BaseIntegrationTest {

  @Autowired
  HitlSearchService searchService;
  @Autowired
  EventIngestService ingest;
  @Autowired
  RunService runService;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  ProjectService projectService;
  @Autowired
  Clock clock;
  @Autowired
  MongoTemplate mongoTemplate;

  private Tenant tenant;
  private Agent agent;

  /// Leaves a tenant with an authenticated project owner and a fresh agent in that project ready for each test.
  @BeforeEach
  void setUp() {
    tenant = mkTenant("org_test", "Test Org");
    setUserAuth(mkUser(tenant, "owner"), Role.MEMBER);
    var project = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
    agent = agentRepository.insert(Agent.create(project.id(), "Demo"));
  }

  /// Project, agent, run, type and source filters each narrow the result set and compose as an `AND`;
  /// an empty types list means no type filter at all.
  @Test
  void filtersComposeAcrossAgentRunTypeAndSource() {
    // realistic seed: an explicit run (run_created, PLATFORM) then events recorded on it
    var mainRun = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
    ingest.ingest(agent, mainRun, Types.Actor.AGENT, new Payload.Note("agent note", false), null);
    ingest.ingest(agent, mainRun, Types.Actor.HUMAN,
        new Payload.Action("human fix", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()), null);
    var sideRun = new ObjectId();
    insert(agent, sideRun, new Payload.Note("side note", false));
    var otherProject = projectService.createProject("Finance", Project.DEFAULT_ICON, "", new Document(), List.of());
    var other = agentRepository.insert(Agent.create(otherProject.id(), "Other"));
    insert(other, other.id(), new Payload.Note("other note", false));

    assertEquals(4, searchService.searchEvents(agent.projectId(), null, null, null, null, null, null, 0, 50).total(),
        "project filter matches the events stamped with the agent's project");
    assertEquals(4, searchService.searchEvents(null, agent.id(), null, null, null, null, null, 0, 50).total(),
        "agent filter spans its runs");
    assertEquals(3, searchService.searchEvents(null, null, mainRun, null, null, null, null, 0, 50).total(),
        "run filter is narrower than its agent");
    assertEquals(3,
        searchService.searchEvents(null, null, null, List.of(EventType.NOTE), null, null, null, 0, 50).total(),
        "single-member types filter");
    assertEquals(4, searchService
        .searchEvents(null, null, null, List.of(EventType.NOTE, EventType.ACTION), null, null, null, 0, 50).total(),
        "multi-member types filter uses `in`");
    assertEquals(1, searchService.searchEvents(null, null, null, null, Types.Actor.HUMAN, null, null, 0, 50).total(),
        "source filter");
    assertEquals(1, searchService
        .searchEvents(null, agent.id(), sideRun, List.of(EventType.NOTE), Types.Actor.AGENT, null, null, 0, 50)
        .total(),
        "all filters compose");
    assertEquals(5, searchService.searchEvents(null, null, null, List.of(), null, null, null, 0, 50).total(),
        "empty types list = no type filter");
  }

  /// The `from`/`to` timestamp range is inclusive at `from`, exclusive at `to`.
  @Test
  void timestampRangeIsHalfOpen() {
    // Event.of stamps wall-clock now() — range tests pin explicit instants off the fixed test Clock
    var t0 = clock.instant();
    insertNoteAt(t0);
    var middle = insertNoteAt(t0.plus(Duration.ofHours(1)));
    insertNoteAt(t0.plus(Duration.ofHours(2)));

    var from = t0.plus(Duration.ofHours(1));
    var to = t0.plus(Duration.ofHours(2));
    var page = searchService.searchEvents(null, null, null, null, null, from, to, 0, 50);

    assertEquals(List.of(middle.id()), page.items().stream().map(Event::id).toList(),
        "from is inclusive, to exclusive");
  }

  /// Pages slice newest-first by `_id`, and `total` reports the full match regardless of `skip`/`limit`.
  @Test
  void paginationSlicesAndTotalIsUnpaginated() {
    var ids = new ArrayList<ObjectId>();
    for (var i = 0; i < 5; i++) {
      var event = insert(agent, agent.id(), new Payload.Note("n" + i, false));
      ids.add(event.id());
    }
    var newestFirst = ids.reversed();

    var page0 = searchService.searchEvents(null, null, null, null, null, null, null, 0, 2);
    var page1 = searchService.searchEvents(null, null, null, null, null, null, null, 1, 2);
    var page2 = searchService.searchEvents(null, null, null, null, null, null, null, 2, 2);
    var page7 = searchService.searchEvents(null, null, null, null, null, null, null, 7, 2);

    assertEquals(newestFirst.subList(0, 2), page0.items().stream().map(Event::id).toList(), "newest first by _id");
    assertEquals(newestFirst.subList(2, 4), page1.items().stream().map(Event::id).toList());
    assertEquals(newestFirst.subList(4, 5), page2.items().stream().map(Event::id).toList());
    assertTrue(page7.items().isEmpty(), "past the end → empty page");
    assertEquals(5, page0.total(), "total ignores the page's skip/limit");
    assertEquals(5, page7.total(), "total stays the full match on every page");
  }

  /// A foreign tenant's events never surface in search results, and the count is tenant-scoped too.
  @Test
  void tenantScopingHidesForeignEvents() {
    var foreignTenant = mkTenant("org_foreign", "Foreign Org");
    var foreignEvent = Event.of(new ObjectId(), new ObjectId(), new ObjectId(), Types.Actor.AGENT,
        Types.Actor.AGENT, new Payload.Note("foreign", false));
    eventRepository.insert(foreignEvent);
    var mine = insert(agent, agent.id(), new Payload.Note("mine", false));

    var page = searchService.searchEvents(null, null, null, null, null, null, null, 0, 50);

    assertEquals(List.of(mine.id()), page.items().stream().map(Event::id).toList(),
        "foreign tenant's events never surface");
    assertEquals(1, page.total(), "the count is tenant-scoped too");
  }

  /// Directly insert one agent-sourced event under the test tenant — precise control over
  /// agent/run/type. Non-agent sources come from the real ingest path.
  private Event insert(Agent agent, ObjectId runId, Payload payload) {
    var event = Event.of(agent.projectId(), agent.id(), runId, Types.Actor.AGENT, Types.Actor.AGENT,
        payload);
    return eventRepository.insert(event);
  }

  /// Insert a note stamped at an explicit instant — auditing owns `timestamp` on insert, so the stored
  /// field is rewritten afterwards (an update is not audited).
  private Event insertNoteAt(Instant timestamp) {
    var event = insert(agent, agent.id(), new Payload.Note("at " + timestamp, false));
    var byId = Query.query(Criteria.where("_id").is(event.id()));
    mongoTemplate.updateFirst(byId, Update.update("timestamp", timestamp), Event.class);
    return event;
  }
}
