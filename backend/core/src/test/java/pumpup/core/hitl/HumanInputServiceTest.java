package pumpup.core.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.data.Form;
import pumpup.domain.data.FormService;
import pumpup.domain.run.*;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.RunTypes.ApprovalRecommendation;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.data.Upload.Owner;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (`BaseIntegrationTest`, real Mongo) for the human input write path:
/// decided/provided event shape (snapshots, `inResponseTo`), transition + patch flow-through, the
/// one-decision-per-request conflict, elicitation answer validation, and runs started from forms.
class HumanInputServiceTest extends BaseIntegrationTest {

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
  @Autowired
  EventRepository eventRepository;
  @Autowired
  FormService formService;
  @Autowired
  HitlQueryService queries;

  private Tenant tenant;
  private Agent demo;
  private ObjectId runId;
  private final ObjectId deciderId = new ObjectId();
  /// Step ids are minted per agent, so the demo graph's are captured here rather than hardcoded.
  private String inProgress;
  private String complete;

  /// Tenant, demo agent (In Progress / Complete step ids captured), and a fresh run on it.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    demo = agentRepository.insert(Agent.create(new ObjectId(), "Demo"));
    inProgress = demo.steps().findStepByLabel("In Progress").orElseThrow().id();
    complete = demo.steps().findStepByLabel("Complete").orElseThrow().id();
    runId = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// An `approval_requested` (with a recommendation) on the seeded `demo` run.
  private Event seedApproval() {
    var recommendation = new ApprovalRecommendation(new Outcome(OutcomeType.APPROVE, null, null), 0.91, "clean");
    var payload = new Payload.ApprovalRequested("Refund $240", Map.of("amount", "240"), List.of(), recommendation);
    return ingest.openRequest(demo, runId, payload);
  }

  /// A form declaring every parameterised arm — bounded date/time, select, multiselect, slider,
  /// integer-only number, email-format text, switch. Only `damage_areas` is required, so one case can
  /// carry one bad answer without also tripping the missing-required check.
  private Event seedElicitationAllArms() {
    var fields = List.<Field> of(
        new Field.DateField("incident_date", "Incident date", null, false, LocalDate.of(2020, 1, 1), null),
        new Field.Select("coverage_type", "Coverage", "Policy coverage", false,
            new LinkedHashSet<>(List.of("collision", "comprehensive"))),
        new Field.Number("amount", "Amount", null, false, 0.0, 100000.0, false),
        new Field.Time("callback_time", "Callback time", null, false, LocalTime.of(9, 0), LocalTime.of(17, 0)),
        new Field.Multiselect("damage_areas", "Damage areas", null, true,
            new LinkedHashSet<>(List.of("front", "rear", "side"))),
        new Field.Slider("severity", "Severity", null, false, 1.0, 10.0, 1.0),
        new Field.Number("claim_count", "Prior claims", null, false, 0.0, null, true),
        new Field.Text("contact_email", "Contact email", null, false, null, null, Field.TextFormat.EMAIL),
        new Field.Switch("urgent", "Urgent", null, false));
    var payload = new Payload.ElicitationRequested("More details", Map.of(), List.of(), fields, List.of());
    return ingest.openRequest(demo, runId, payload);
  }

  /// A form with one required single-file field and one optional multi-file field.
  private Event seedFileElicitation() {
    var fields = List.<Field> of(
        new Field.FileField("policy_doc", "Signed policy", null, true, false),
        new Field.FileField("evidence", "Evidence", null, false, true));
    var payload = new Payload.ElicitationRequested("Need the docs", Map.of(), List.of(), fields, List.of());
    return ingest.openRequest(demo, runId, payload);
  }

  /// The `[{uploadId, label}]` wire value for one file answer.
  private static List<Map<String, Object>> mkFileAnswer(ObjectId uploadId, String label) {
    return List.of(Map.of("uploadId", uploadId.toHexString(), "label", label));
  }

  /// An approval decision event is self-contained: source/owner split, `inResponseTo`, and the
  /// request's recommendation copied in.
  @Test
  void approvalResponseEmitsSelfContainedDecisionEvent() {
    var request = seedApproval();

    var outcome = new Outcome(OutcomeType.EDIT_AND_APPROVE, "reduced to $200", null);
    var decided = decisions.recordApprovalResponse(request.id(), outcome, null, deciderId);

    assertEquals(EventType.APPROVAL_DECIDED, decided.eventType());
    assertEquals(Types.Actor.HUMAN, decided.source());
    assertEquals(Types.Actor.AGENT, decided.owner(), "owner = the pending step's owner, not the source");
    assertEquals(request.id(), decided.inResponseTo());

    if (decided.payload() instanceof Payload.ApprovalDecided(var out, var authority, var snapshot)) {
      assertEquals(outcome, out);
      assertEquals(deciderId, authority.subject());
      assertEquals(Set.of(), authority.tags(), "tags empty until the authority model lands");
      assertEquals(0.91, snapshot.confidence(), 1e-9, "request recommendation copied — self-contained decision");
    } else {
      fail("decision payload is not a typed ApprovalDecided");
    }
  }

  /// A decision's transition applies atomically with the decision event, closing the run on a
  /// terminal step.
  @Test
  void approvalResponseAppliesTransitionAtomically() {
    // hop off the initial Ready step first — Complete is only reachable from In Progress
    ingest.ingest(demo, runId, Types.Actor.AGENT,
        new Payload.Action("start", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()), inProgress);
    var request = seedApproval();

    // decisions carry a transition but no metadata patch — the agent owns governed state
    var decided = decisions.recordApprovalResponse(request.id(), new Outcome(OutcomeType.APPROVE, null, null),
        complete, deciderId);

    assertEquals(complete, decided.transitionTo());
    assertEquals("Complete", decided.transitionToLabel());

    var run = runRepository.findById(decided.runId()).orElseThrow();
    assertEquals(complete, run.currentStepId());
    assertEquals(Run.Status.DONE, run.status(), "terminal decision closes the run");
  }

  /// Deciding an already-decided request is a 409 — one decision per request.
  @Test
  void secondApprovalResponseConflicts() {
    var request = seedApproval();
    decisions.recordApprovalResponse(request.id(), new Outcome(OutcomeType.APPROVE, null, null), null,
        deciderId);

    // v1 = one decision per request; a re-decide is a conflict via existsByInResponseTo
    assertThrows(ConflictException.class,
        () -> decisions.recordApprovalResponse(request.id(), new Outcome(OutcomeType.REJECT, null, "dup"), null,
            deciderId));
  }

  /// Deciding an unknown request id, or a non-approval event (e.g. a note), is a 404 — not a pending request.
  @Test
  void approvalResponseOnAnUnknownOrNonApprovalEventIsNotFound() {
    var note = ingest.ingest(demo, runId, Types.Actor.AGENT, new Payload.Note("fyi", false), null);
    for (var id : List.of(new ObjectId(), note.id()))
      assertThrows(ResourceNotFoundException.class,
          () -> decisions.recordApprovalResponse(id, new Outcome(OutcomeType.APPROVE, null, null), null, deciderId));
  }

  /// An explicit null on an optional field is accepted and recorded as given, not dropped.
  @Test
  void infoResponseNullOptionalAnswerIsAccepted() {
    var request = seedElicitationAllArms();
    // FE form serialization commonly sends an untouched optional field as an explicit null
    var answers = new HashMap<String, Object>(Map.of("damage_areas", List.of("front")));
    answers.put("amount", null);

    var provided = decisions.recordInfoResponse(request.id(), answers, null, deciderId);
    var payload = assertInstanceOf(Payload.ElicitationProvided.class, provided.payload());
    assertEquals(answers, payload.answers(), "the explicit null is recorded as given, not dropped");
  }

  /// One bad answer per case against the all-arms form — the per-arm wire-type, bounds, membership
  /// and format rules `HumanInputService.validateAnswer` enforces.
  @ParameterizedTest(name = "{0}")
  @MethodSource("mkInvalidAnswerCases")
  void infoResponseInvalidAnswerIsRejected(String why, Map<String, Object> answers) {
    var request = seedElicitationAllArms();
    assertThrows(ValidationException.class,
        () -> decisions.recordInfoResponse(request.id(), answers, null, deciderId), why);
  }

  /// The rejection cases — each answers the required `damage_areas` validly except the three probing it
  /// itself, so every failure is attributable to its one bad answer.
  static Stream<Arguments> mkInvalidAnswerCases() {
    var ok = List.of("front");
    return Stream.of(
        Arguments.of("required answer missing", Map.<String, Object> of("severity", 7)),
        Arguments.of("field id not declared", Map.<String, Object> of("damage_areas", ok, "bogus", "x")),
        Arguments.of("select option not declared",
            Map.<String, Object> of("damage_areas", ok, "coverage_type", "third_party")),
        Arguments.of("number answered with a string",
            Map.<String, Object> of("damage_areas", ok, "amount", "not a number")),
        Arguments.of("date below the declared min",
            Map.<String, Object> of("damage_areas", ok, "incident_date", "2019-12-31")),
        Arguments.of("unparsable date",
            Map.<String, Object> of("damage_areas", ok, "incident_date", "not-a-date")),
        Arguments.of("time outside the declared bounds",
            Map.<String, Object> of("damage_areas", ok, "callback_time", "18:00")),
        Arguments.of("multiselect element not a declared option",
            Map.<String, Object> of("damage_areas", List.of("front", "roof"))),
        Arguments.of("required multiselect left empty",
            Map.<String, Object> of("damage_areas", List.of())),
        Arguments.of("slider above max",
            Map.<String, Object> of("damage_areas", ok, "severity", 11)),
        Arguments.of("fractional value on an integer-only number",
            Map.<String, Object> of("damage_areas", ok, "claim_count", 1.5)),
        Arguments.of("malformed email on a format-gated text",
            Map.<String, Object> of("damage_areas", ok, "contact_email", "not-an-email")),
        Arguments.of("non-boolean on a switch",
            Map.<String, Object> of("damage_areas", ok, "urgent", "yes")));
  }

  /// A file answer is claimed onto the run in the same transaction: the upload's deadline clears and its
  /// back-refs point at the run + the provided event, which also records the contributed file set.
  @Test
  void infoResponseClaimsFileAnswersOntoTheRun() {
    var request = seedFileElicitation();
    var policy = seedUpload(tenant.id());
    var shot1 = seedUpload(tenant.id());
    var shot2 = seedUpload(tenant.id());
    var evidence = List.of(
        Map.<String, Object> of("uploadId", shot1.id().toHexString(), "label", "one.png"),
        Map.<String, Object> of("uploadId", shot2.id().toHexString(), "label", "two.png"));
    var answers = Map.<String, Object> of("policy_doc", mkFileAnswer(policy.id(), "policy.pdf"), "evidence", evidence);

    var provided = decisions.recordInfoResponse(request.id(), answers, null, deciderId);

    var payload = assertInstanceOf(Payload.ElicitationProvided.class, provided.payload());
    assertEquals(answers, payload.answers(), "the answer bag keeps the wire shape verbatim");
    var expected = List.of(new Attachment(policy.id(), "policy.pdf"), new Attachment(shot1.id(), "one.png"),
        new Attachment(shot2.id(), "two.png"));
    assertEquals(expected, payload.addAttachments());
    var run = runRepository.findById(runId).orElseThrow();
    assertEquals(expected, run.working().files());
    assertNull(run.waitingSince(), "answering clears the wait");
    var claimed = uploadRepository.findById(policy.id()).orElseThrow();
    assertNull(claimed.expiresAt());
    assertEquals(new Owner.Run(runId, provided.id()), claimed.owner());
  }

  /// A bad upload id is a claim failure inside the ingest txn — the response event rolls back and the
  /// run keeps waiting, so the human can retry.
  @Test
  void infoResponseWithAnUnclaimableUploadRollsBack() {
    var request = seedFileElicitation();
    var already = seedUpload(tenant.id());
    var otherRunId = runService.createRun(demo, "Other case", RunData.empty(), new Origin.ManualOrigin()).id();
    ingest.ingest(demo, otherRunId, Types.Actor.AGENT, new Payload.Action("did", new Document(),
        new WorkingPatch(Types.MetadataPatch.empty(), List.of(new Attachment(already.id(), "doc"))),
        OutputPatch.empty(),
        List.of()), null);

    assertThrows(ValidationException.class, () -> decisions.recordInfoResponse(request.id(),
        Map.of("policy_doc", mkFileAnswer(new ObjectId(), "ghost.pdf")), null, deciderId), "unknown upload");
    assertThrows(ValidationException.class, () -> decisions.recordInfoResponse(request.id(),
        Map.of("policy_doc", mkFileAnswer(already.id(), "doc")), null, deciderId), "upload claimed by another run");

    assertFalse(eventRepository.existsByInResponseTo(request.id()), "no response event recorded");
    assertNotNull(runRepository.findById(runId).orElseThrow().waitingSince(), "run still waiting");
  }

  /// Wire-shape rules for a file answer: count against `multiple`, required non-empty, well-formed entries.
  @ParameterizedTest(name = "{0}")
  @MethodSource("mkInvalidFileAnswerCases")
  void infoResponseInvalidFileAnswerIsRejected(String why, Object policyDoc) {
    var request = seedFileElicitation();
    assertThrows(ValidationException.class,
        () -> decisions.recordInfoResponse(request.id(), Map.of("policy_doc", policyDoc), null, deciderId), why);
  }

  /// The rejection cases for a single-file field's wire shape — one bad case per rule.
  static Stream<Arguments> mkInvalidFileAnswerCases() {
    var one = Map.of("uploadId", new ObjectId().toHexString(), "label", "a.pdf");
    return Stream.of(
        Arguments.of("two files on a single-file field", List.of(one, one)),
        Arguments.of("required file field left empty", List.of()),
        Arguments.of("bare id instead of {uploadId, label}", List.of(new ObjectId().toHexString())),
        Arguments.of("missing label", List.of(Map.of("uploadId", new ObjectId().toHexString()))),
        Arguments.of("malformed upload id", List.of(Map.of("uploadId", "nope", "label", "a.pdf"))),
        Arguments.of("null element", Collections.singletonList(null)));
  }

  /// Happy path across the parameterised arms, recorded verbatim with who answered — also proves the
  /// `LocalTime`/`LocalDate` bounds survive the Mongo round-trip (the request event is re-read before validation).
  @Test
  void infoResponseAcceptsParameterisedAnswers() {
    var request = seedElicitationAllArms();
    var answers = Map.<String, Object> of(
        "incident_date", "2026-05-14", "coverage_type", "collision", "amount", 4200,
        "callback_time", "10:30", "damage_areas", List.of("front", "rear"), "severity", 7,
        "claim_count", 2, "contact_email", "jane@example.com", "urgent", true);

    var provided = decisions.recordInfoResponse(request.id(), answers, null, deciderId);

    assertEquals(EventType.ELICITATION_PROVIDED, provided.eventType());
    assertEquals(Types.Actor.HUMAN, provided.source());
    assertEquals(request.id(), provided.inResponseTo());
    if (provided.payload() instanceof Payload.ElicitationProvided(var stored, var answeredBy, var added)) {
      assertEquals(answers, stored, "every arm's answer is recorded verbatim — no coercion");
      assertEquals(deciderId, answeredBy);
      assertEquals(List.of(), added, "no file fields → nothing contributed");
    } else {
      fail("response payload is not a typed ElicitationProvided");
    }
  }

  /// A decline closes the request and clears the wait with the run on the same step; a second answer is a 409.
  @Test
  void infoDeclineClosesTheRequestAndKeepsTheStep() {
    var request = seedFileElicitation();
    var stepBefore = runRepository.findById(runId).orElseThrow().currentStepId();

    var declined = decisions.recordInfoDecline(request.id(), "already called them", deciderId);

    assertEquals(EventType.ELICITATION_DECLINED, declined.eventType());
    assertEquals(request.id(), declined.inResponseTo());
    assertEquals(new Payload.ElicitationDeclined("already called them", deciderId), declined.payload());
    var run = runRepository.findById(runId).orElseThrow();
    assertNull(run.waitingSince(), "the wait clears");
    assertNotEquals(Run.Status.WAITING, run.status());
    assertEquals(stepBefore, run.currentStepId(), "a decline never transitions");
    assertEquals(List.of(), queries.findOpenRequests(run), "the request is no longer open");
    assertThrows(ConflictException.class,
        () -> decisions.recordInfoResponse(request.id(), Map.of(), null, deciderId));
  }

  /// A decline names an info request; an approval request is not one, so it is a 404.
  @Test
  void infoDeclineOnAnApprovalRequestIsNotFound() {
    var request = seedApproval();
    assertThrows(ResourceNotFoundException.class, () -> decisions.recordInfoDecline(request.id(), null, deciderId));
  }

  /* Forms */

  /// A form on the demo agent: a required text field, an optional number and an optional multi-file field.
  private Form seedForm() {
    var fields = List.<Field> of(
        new Field.Text("customer", "Customer", null, true, null, null, null),
        new Field.Number("amount", "Amount", null, false, 0.0, null, false),
        new Field.FileField("receipts", "Receipts", null, false, true));
    return formService.createForm(demo.projectId(), demo.id(), "Refund request", "", fields);
  }

  /// A submitted form starts a run of its agent with a form origin: the answers and notes are the input data, a file
  /// answer as its file names and an explicit null left out, the files are the input files, and input text is empty.
  @Test
  void submitFormStartsARunFromTheAnswers() {
    var form = seedForm();
    var scan = seedUpload(tenant.id());
    var answers = new HashMap<String, Object>();
    answers.put("customer", "Ada");
    answers.put("amount", null);
    answers.put("receipts", mkFileAnswer(scan.id(), "scan.pdf"));

    var run = decisions.submitForm(form.id(), answers, "Please refund", false);

    assertEquals(demo.id(), run.agentId());
    assertEquals(new Origin.FormOrigin(form.id(), false), run.origin());
    assertTrue(run.name().startsWith("Refund request · "), run.name());
    var input = runRepository.findByIdThrow(run.id()).input();
    var data = Map.of("customer", "Ada", "receipts", List.of("scan.pdf"), HumanInputService.EXTRA_NOTES,
        "Please refund");
    assertEquals(new Document(data), input.data());
    assertEquals(List.of(new Attachment(scan.id(), "scan.pdf")), input.files());
    assertEquals("", input.text());
  }

  /// A missing required answer and a wrong-typed answer are refused, and no run starts.
  @Test
  void submitFormRefusesBadAnswers() {
    var form = seedForm();

    assertAll(
        () -> assertThrows(ValidationException.class,
            () -> decisions.submitForm(form.id(), Map.of("amount", 5), "", false)),
        () -> assertThrows(ValidationException.class,
            () -> decisions.submitForm(form.id(), Map.of("customer", "Ada", "amount", "lots"), "", false)));
    assertEquals(List.of(runId), runRepository.findByAgentId(demo.id()).stream().map(Run::id).toList());
  }

  /// An unknown form is a 404.
  @Test
  void submitFormRefusesAnUnknownForm() {
    var unknown = new ObjectId();
    assertThrows(ResourceNotFoundException.class, () -> decisions.submitForm(unknown, Map.of(), "", false));
  }
}
