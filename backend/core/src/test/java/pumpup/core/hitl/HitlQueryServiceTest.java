package pumpup.core.hitl;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunRepository;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real Mongo) for the per-run reads: an unanswered request
/// shows, an answered one drops out, the view stays run-scoped, and the event tail pages forward on
/// its `_id` cursor. Each request lands on its own explicit run.
class HitlQueryServiceTest extends BaseIntegrationTest {

  @Autowired
  HitlQueryService queries;
  @Autowired
  HumanInputService decisions;
  @Autowired
  EventIngestService ingest;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunService runService;
  @Autowired
  RunRepository runRepository;

  private Tenant tenant;
  private Agent projA;
  private Agent projB;
  private final ObjectId deciderId = new ObjectId();

  /// Tenant and two agents (`proj_a`, `proj_b`) — runs are created per-test on whichever is needed.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    projA = agentRepository.insert(Agent.create(new ObjectId(), "proj_a"));
    projB = agentRepository.insert(Agent.create(new ObjectId(), "proj_b"));
  }

  /// A fresh run on the given agent.
  private ObjectId newRun(Agent agent, String label) {
    return runService.createRun(agent, "Case " + label, RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// An `approval_requested` on a fresh run in the given agent.
  private Event seedApproval(Agent agent, String label) {
    var payload = new Payload.ApprovalRequested("Approve " + label, Map.of(), List.of(), null);
    var runId = newRun(agent, label);
    return ingest.openRequest(agent, runId, payload);
  }

  /// An `elicitation_requested` with one optional text-area field, on a fresh run in the given agent.
  private Event seedElicitation(Agent agent, String label) {
    var fields = List.<Field> of(new Field.TextArea("notes", "Notes", null, false, null, null));
    var payload = new Payload.ElicitationRequested("Need " + label, Map.of(), List.of(), fields, List.of());
    var runId = newRun(agent, label);
    return ingest.openRequest(agent, runId, payload);
  }

  /// The run's open requests — the query takes the run itself, so its status can gate them.
  private List<Event> findOpen(ObjectId runId) {
    return queries.findOpenRequests(runRepository.findByIdThrow(runId));
  }

  /// Open requests are scoped to their own run and drop from view once answered.
  @Test
  void openRequestsAreRunScopedAndDropWhenAnswered() {
    var inA = seedApproval(projA, "q8");
    var inB = seedElicitation(projB, "q9");

    assertEquals(List.of(inA.id()), findOpen(inA.runId()).stream().map(Event::id).toList());
    assertEquals(List.of(inB.id()), findOpen(inB.runId()).stream().map(Event::id).toList());

    decisions.recordInfoResponse(inB.id(), Map.of("notes", "all good"), null, deciderId);
    assertTrue(findOpen(inB.runId()).isEmpty(), "answered request leaves the run view");
  }

  /// A halted run's open request is dormant, not offered, until the run resumes.
  @Test
  void aHaltedRunOffersNoOpenRequestsUntilResumed() {
    var request = seedApproval(projA, "q10");
    runService.stopRun(request.runId(), Run.Status.CANCELLED, "changed my mind", false);
    assertTrue(findOpen(request.runId()).isEmpty(), "a halted run's gate is dormant, not actionable");

    runService.resumeRun(request.runId(), null, Types.Actor.HUMAN);
    assertEquals(List.of(request.id()), findOpen(request.runId()).stream().map(Event::id).toList(),
        "resuming brings the unanswered gate back");
  }

  /// The run event tail pages forward on its `_id` cursor without repeating or dropping events.
  @Test
  void runEventsPagesForwardOnTheIdCursor() {
    var runId = seedApproval(projA, "q11").runId();
    ingest.ingest(projA, runId, Types.Actor.AGENT, new Payload.Note("one", false), null);
    ingest.ingest(projA, runId, Types.Actor.AGENT, new Payload.Note("two", false), null);

    var tail = queries.findRunEvents(runId, null, 10).stream().map(Event::id).toList();
    assertEquals(4, tail.size(), "run_created, the request, and both notes");

    // the caller pages on the last id it saw; `_id > cursor` excludes it, so the walk neither repeats nor drops
    var page1 = queries.findRunEvents(runId, null, 2).stream().map(Event::id).toList();
    var page2 = queries.findRunEvents(runId, page1.getLast(), 2).stream().map(Event::id).toList();
    assertEquals(tail, Stream.concat(page1.stream(), page2.stream()).toList());
    assertTrue(queries.findRunEvents(runId, tail.getLast(), 2).isEmpty(), "a cursor at the tail reads empty");
  }
}
