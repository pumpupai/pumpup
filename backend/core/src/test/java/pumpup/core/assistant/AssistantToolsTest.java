package pumpup.core.assistant;

import module java.base;

import gg.jte.generated.precompiled.Templates;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.session.Session;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.json.JsonMapper;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.ai.MongoSessionRepository;
import pumpup.core.hitl.AuthoringService.TextFile;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.hitl.HitlQueryService;
import pumpup.core.upload.UploadService;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.domain.data.TableRepository;
import pumpup.domain.data.TableRowRepository;
import pumpup.domain.data.TableService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.data.FormRepository;
import pumpup.domain.data.FormService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.data.Upload;
import pumpup.domain.project.Project;
import pumpup.infra.auth.AuthUtils;
import pumpup.core.assistant.AssistantTypes.MetadataPatchDto;
import pumpup.core.assistant.AssistantTypes.SkippedRun;

import static org.junit.jupiter.api.Assertions.*;

/// The chat's tools change the chat's project and its agents, and read, cancel and answer its runs; another project's
/// agent,
/// run or request is refused.
class AssistantToolsTest extends BaseIntegrationTest {

  @Autowired
  ProjectBuildTools buildTools;
  @Autowired
  ProjectRunTools runTools;
  @Autowired
  TextTools textTools;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventIngestService ingest;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  HitlQueryService queries;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  Templates templates;
  @Autowired
  UploadService uploadService;
  @Autowired
  ProjectService projectService;
  @Autowired
  MongoSessionRepository sessionRepository;
  @Autowired
  FormService formService;
  @Autowired
  FormRepository formRepository;
  @Autowired
  TableService tableService;
  @Autowired
  TableRepository tableRepository;
  @Autowired
  TableRowRepository tableRowRepository;

  private Tenant tenant;
  private Project project;
  private Agent demo;
  private Agent otherAgent;
  private ToolContext ctx;

  /// Seed the chat's project with one agent, and a second project in the same tenant with one agent.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    var userId = AuthUtils.getPrincipal().userId();
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, userId));
    demo = agentRepository.insert(Agent.create(project.id(), "Demo"));
    var other = projectRepository.insert(Project.create("Finance", Project.DEFAULT_ICON, userId));
    otherAgent = agentRepository.insert(Agent.create(other.id(), "Invoices"));
    ctx = new ToolContext(Map.of(ProjectBuildTools.CTX_PROJECT, project));
  }

  /* Scope */

  /// An agent or run of another project in the tenant is refused, by the chat's project name; nothing changes.
  @Test
  void refusesAnotherProjectsAgentAndRun() {
    var agentId = otherAgent.id().toString();
    var otherRun = ingest.createRun(otherAgent, "Invoice 1", RunData.empty(), new Origin.ManualOrigin());
    var runId = otherRun.id().toString();
    var patch = new MetadataPatchDto(Map.of("k", "v"), null, null);
    agentService.addNewMcpTools(otherAgent, List.of("linear_search"));

    var e = assertThrows(IllegalArgumentException.class, () -> buildTools.updateAgentMetadata(agentId, patch, ctx));
    assertEquals("This chat can only change project Ops", e.getMessage());
    assertAll(
        () -> assertThrows(IllegalArgumentException.class, () -> buildTools.deleteAgent(agentId, ctx)),
        () -> assertThrows(IllegalArgumentException.class,
            () -> buildTools.removeAgentTools(agentId, Set.of("linear_search"), ctx)),
        () -> assertThrows(IllegalArgumentException.class,
            () -> runTools.startRun(agentId, "Invoice 2", null, null, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.getRun(runId, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.listRunEvents(runId, null, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.readRunTranscript(runId, 1, ctx)));
    assertTrue(agentRepository.findById(otherAgent.id()).isPresent());
    assertTrue(agentRepository.findByIdThrow(otherAgent.id()).metadata().isEmpty());
    assertEquals(List.of("linear_search"), List.copyOf(agentRepository.findByIdThrow(otherAgent.id()).mcpTools()));
    assertEquals(1, runRepository.findByAgentId(otherAgent.id()).size());
  }

  /// A form of another project, or a form bound to another project's agent, is refused; nothing changes.
  @Test
  void refusesAnotherProjectsForm() {
    var fields = List.<Field> of(new Field.Text("customer", "Customer", null, true, null, null, null));
    var otherForm = formService.createForm(otherAgent.projectId(), otherAgent.id(), "Bills", "", fields);
    var formId = otherForm.id().toString();
    var otherAgentId = otherAgent.id().toString();
    var demoId = demo.id().toString();

    assertAll(
        () -> assertThrows(IllegalArgumentException.class,
            () -> buildTools.saveForm(null, "Intake", null, otherAgentId, fields, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class,
            () -> buildTools.saveForm(formId, "Intake", null, demoId, fields, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> buildTools.deleteForm(formId, ctx)));
    assertEquals("Bills", formRepository.findByIdThrow(otherForm.id()).name());
    assertTrue(formRepository.findByProjectIdOrderByIdAsc(project.id()).isEmpty());
  }

  /* Tables */

  /// saveTable creates, then changes the table; a new key field is refused while it has rows, and allowed once they
  /// are cleared; deleteTable removes it.
  @Test
  void savesClearsAndDeletesATable() {
    var created = buildTools.saveTable(null, "Seen", null, "listing_id", ctx);
    var tableId = created.id().toString();
    var table = tableRepository.findByIdThrow(created.id());
    tableService.insertRows(table, List.of(new Document("listing_id", "a1")));

    buildTools.saveTable(tableId, "Seen listings", "One row per listing", "listing_id", ctx);
    var renamed = tableRepository.findByIdThrow(created.id());
    assertEquals("Seen listings", renamed.name());
    assertEquals("One row per listing", renamed.description());

    assertThrows(ConflictException.class, () -> buildTools.saveTable(tableId, "Seen listings", null, "url", ctx));
    buildTools.clearTableRows(tableId, ctx);
    assertEquals(0, tableRowRepository.countByTableId(created.id()));
    buildTools.saveTable(tableId, "Seen listings", null, "url", ctx);
    assertEquals("url", tableRepository.findByIdThrow(created.id()).keyField());

    buildTools.deleteTable(tableId, ctx);
    assertTrue(tableRepository.findById(created.id()).isEmpty());
  }

  /// findTableRows reads the chat's project's table with a filter and sort as JSON text.
  @Test
  void findsTableRows() {
    var table = tableService.createTable(project.id(), "Seen", "", "listing_id");
    for (var i = 1; i <= 3; i++)
      tableService.insertRows(table, List.of(new Document("listing_id", "a%d".formatted(i)).append("price", i * 10)));

    var found = runTools.findTableRows(table.id().toString(), "{\"price\": {\"$gte\": 20}}", "{\"price\": -1}",
        null, null, ctx);

    assertEquals(List.of(30, 20), found.stream().map(row -> row.get("price")).toList());
    assertThrows(ValidationException.class, () -> runTools.findTableRows(table.id().toString(), "{price", null,
        null, null, ctx));
  }

  /// aggregateTableRows runs a pipeline given as JSON text over the chat's project's table.
  @Test
  void aggregatesTableRows() {
    var table = tableService.createTable(project.id(), "Seen", "", "listing_id");
    for (var i = 1; i <= 3; i++)
      tableService.insertRows(table, List.of(new Document("listing_id", "a%d".formatted(i)).append("price", i * 10)));

    var found = runTools.aggregateTableRows(table.id().toString(),
        "[{\"$group\": {\"_id\": null, \"total\": {\"$sum\": \"$price\"}}}]", ctx);

    assertEquals(List.of(new Document("_id", null).append("total", 60)), found);
  }

  /// A table of another project is refused by every table tool; nothing changes.
  @Test
  void refusesAnotherProjectsTable() {
    var otherTable = tableService.createTable(otherAgent.projectId(), "Bills", "", "bill_id");
    var tableId = otherTable.id().toString();

    assertAll(
        () -> assertThrows(IllegalArgumentException.class,
            () -> buildTools.saveTable(tableId, "Mine", null, "bill_id", ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> buildTools.clearTableRows(tableId, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> buildTools.deleteTable(tableId, ctx)),
        () -> assertThrows(IllegalArgumentException.class,
            () -> runTools.findTableRows(tableId, null, null, null, null, ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.aggregateTableRows(tableId, "[]", ctx)));
    assertEquals("Bills", tableRepository.findByIdThrow(otherTable.id()).name());
  }

  /// A started run is a manual run of the agent with the data, text and files it was given.
  @Test
  void startsARunWithItsInput() {
    var files = List.of(new TextFile("invoice.txt", "INV-1 £40"));

    var started = runTools.startRun(demo.id().toString(), "Case 1", Map.of("invoice", "INV-1"), "Check the total",
        files, ctx);

    var run = runRepository.findByIdThrow(started.id());
    assertAll(
        () -> assertEquals(demo.id(), run.agentId()),
        () -> assertEquals("Case 1", run.name()),
        () -> assertEquals(new Origin.ManualOrigin(), run.origin()),
        () -> assertEquals("INV-1", run.input().data().get("invoice")),
        () -> assertEquals("Check the total", run.input().text()),
        () -> assertEquals(List.of("invoice.txt"), run.input().files().stream().map(Types.Attachment::label).toList()));
  }

  /// The run list holds the chat's project's runs only.
  @Test
  void listsTheChatsProjectRunsOnly() {
    var mine = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    ingest.createRun(otherAgent, "Invoice 1", RunData.empty(), new Origin.ManualOrigin());

    var listed = runTools.listRuns(null, null, null, null, ctx);

    assertEquals(List.of(mine.id()), listed.items().stream().map(item -> item.id()).toList());
  }

  /// The event cursor is exclusive, so it pages the history forward rather than repeating the last row.
  @Test
  void pagesRunEventsForward() {
    var run = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    // a second event, so a one-row page has a boundary to cross
    ingest.ingest(demo, run.id(), Types.Actor.AGENT, new Payload.Note("working", false), null);
    var id = run.id().toString();

    var first = runTools.listRunEvents(id, null, 1, ctx);
    assertEquals(List.of("RUN_CREATED"), first.items().stream().map(item -> item.eventType().name()).toList());
    assertEquals(first.items().getFirst().id(), first.nextCursor(), "the cursor trails the page's last row");

    var next = runTools.listRunEvents(id, Objects.requireNonNull(first.nextCursor()).toString(), 1, ctx);
    assertEquals(List.of("NOTE"), next.items().stream().map(item -> item.eventType().name()).toList(),
        "the next page starts after the cursor, not on it");
  }

  /// The transcript lists every turn, then shows the asked-for one; a turn outside the index is refused.
  @Test
  void readsOneTurnOfTheTranscript() {
    var run = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var sessionId = run.id().toString();
    sessionRepository
        .save(Session.builder().id(sessionId).metadata(SessionAttributes.PRINCIPAL_NAME, tenant.id().toString())
            .build());
    appendEvent(sessionId, "u1", new UserMessage("Current time: Monday"));
    appendEvent(sessionId, "a1", AssistantMessage.builder().content("Planning the first look").build());
    appendEvent(sessionId, "u2", new UserMessage("Current time: Tuesday"));
    var call = new ToolCall("c1", "function", "Bash", "{\"command\":\"ls\"}");
    appendEvent(sessionId, "a2", AssistantMessage.builder().content("").toolCalls(List.of(call)).build());

    var shown = runTools.readRunTranscript(sessionId, 2, ctx);

    assertAll(
        () -> assertTrue(shown.contains("2 turns"), shown),
        () -> assertTrue(shown.contains("0 tool calls"), shown),
        () -> assertTrue(shown.contains("1 tool call  <- shown"), shown),
        () -> assertTrue(shown.contains("## Turn 2"), shown),
        () -> assertTrue(shown.contains("[call Bash "), shown),
        () -> assertTrue(shown.contains("{\"command\":\"ls\"}"), shown),
        () -> assertFalse(shown.contains("Planning the first look"), "turn 1's messages are not shown"));
    assertThrows(ValidationException.class, () -> runTools.readRunTranscript(sessionId, 3, ctx));
    assertThrows(ValidationException.class, () -> runTools.readRunTranscript(sessionId, 0, ctx));
  }

  private void appendEvent(String sessionId, String id, Message message) {
    sessionRepository.appendEvent(SessionEvent.builder().id(id).sessionId(sessionId).message(message).build());
  }

  /* Cancel and requests */

  /// The project's run is cancelled; another project's run and a missing id are skipped with why, and stay as
  /// they were.
  @Test
  void cancelsTheProjectsRunsAndSkipsTheRest() {
    var mine = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var theirs = ingest.createRun(otherAgent, "Invoice 1", RunData.empty(), new Origin.ManualOrigin());
    var missing = new ObjectId().toString();
    var ids = List.of(mine.id().toString(), theirs.id().toString(), missing);

    var result = runTools.cancelRuns(ids, "duplicates", ctx);

    assertEquals(List.of(mine.id()), result.cancelled().stream().map(r -> r.id()).toList());
    var expected = List.of(new SkippedRun(theirs.id().toString(), "not a run of project Ops"),
        new SkippedRun(missing, "no such run"));
    assertEquals(expected, result.skipped());
    assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(mine.id()).status());
    assertNotEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(theirs.id()).status());
  }

  /// A malformed id refuses the whole call: the valid run listed before it is not cancelled.
  @Test
  void refusesAMalformedIdBeforeAnyCancel() {
    var mine = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var ids = List.of(mine.id().toString(), "Case 2");

    assertThrows(IllegalArgumentException.class, () -> runTools.cancelRuns(ids, null, ctx));

    assertNotEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(mine.id()).status());
  }

  /// Each request tool refuses another project's request, by the chat's project name; the request stays open.
  @Test
  void refusesAnotherProjectsRequest() {
    // one open request per run, so one run each
    var run1 = ingest.createRun(otherAgent, "Invoice 1", RunData.empty(), new Origin.ManualOrigin());
    var run2 = ingest.createRun(otherAgent, "Invoice 2", RunData.empty(), new Origin.ManualOrigin());
    var approval = ingest.openRequest(otherAgent, run1.id(), mkApprovalRequest());
    var info = ingest.openRequest(otherAgent, run2.id(), mkInfoRequest());
    var approvalId = approval.id().toString();
    var infoId = info.id().toString();
    var approve = new Outcome(OutcomeType.APPROVE, null, null);

    var e = assertThrows(IllegalArgumentException.class, () -> runTools.getRequest(approvalId, ctx));
    assertEquals("This chat can only use the runs of project Ops", e.getMessage());
    assertAll(
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.decideApproval(approvalId, approve, ctx)),
        () -> assertThrows(IllegalArgumentException.class,
            () -> runTools.provideInfo(infoId, Map.of("customer", "Acme"), ctx)),
        () -> assertThrows(IllegalArgumentException.class, () -> runTools.declineInfo(infoId, null, ctx)));
    assertTrue(queries.isPending(approval));
    assertTrue(queries.isPending(info));
  }

  /// A decision on the project's approval request is recorded with the sender as the decider, and closes it.
  @Test
  void decidesAnApprovalAsTheSender() {
    var run = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var request = ingest.openRequest(demo, run.id(), mkApprovalRequest());
    var outcome = new Outcome(OutcomeType.REJECT, "wrong customer", null);

    var detail = runTools.decideApproval(request.id().toString(), outcome, ctx);

    var decided = findResponse(request, EventType.APPROVAL_DECIDED);
    assertTrue(decided.payload() instanceof Payload.ApprovalDecided(var out, var authority, _)
        && out.equals(outcome) && authority != null && senderId().equals(authority.subject()), decided.toString());
    assertEquals(List.of(), detail.openRequests());
  }

  /// Answers to the project's information request are recorded with the sender as the answerer, and close it.
  @Test
  void providesInfoAsTheSender() {
    var run = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var request = ingest.openRequest(demo, run.id(), mkInfoRequest());

    var detail = runTools.provideInfo(request.id().toString(), Map.of("customer", "Acme"), ctx);

    var provided = findResponse(request, EventType.ELICITATION_PROVIDED);
    var expected = new Payload.ElicitationProvided(Map.of("customer", "Acme"), senderId(), List.of());
    assertEquals(expected, provided.payload());
    assertEquals(List.of(), detail.openRequests());
  }

  /// A decline of the project's information request is recorded with the sender and the note, and closes it.
  @Test
  void declinesInfoAsTheSender() {
    var run = ingest.createRun(demo, "Case 1", RunData.empty(), new Origin.ManualOrigin());
    var request = ingest.openRequest(demo, run.id(), mkInfoRequest());

    var detail = runTools.declineInfo(request.id().toString(), "already called them", ctx);

    var declined = findResponse(request, EventType.ELICITATION_DECLINED);
    assertEquals(new Payload.ElicitationDeclined("already called them", senderId()), declined.payload());
    assertEquals(List.of(), detail.openRequests());
  }

  /// An approval request with no recommendation.
  private static Payload.ApprovalRequested mkApprovalRequest() {
    return new Payload.ApprovalRequested("Refund $240", Map.of(), List.of(), null);
  }

  /// An information request with one required text field, `customer`.
  private static Payload.ElicitationRequested mkInfoRequest() {
    var fields = List.<Field> of(new Field.Text("customer", "Customer", null, true, null, null, null));
    return new Payload.ElicitationRequested("Who is it for?", Map.of(), List.of(), fields, List.of());
  }

  /// The one response event of `type` to `request`.
  private Event findResponse(Event request, EventType type) {
    var responses = eventRepository.findByInResponseToInAndEventTypeIn(List.of(request.id()), Set.of(type));
    assertEquals(1, responses.size(), responses.toString());
    return responses.getFirst();
  }

  /// The signed-in user, who sends the chat message in these tests.
  private static ObjectId senderId() {
    return AuthUtils.getPrincipal().userId();
  }

  /* Project */

  /// Update sets the name and icon, a null field unchanged and nothing at all refused; a metadata patch moves the
  /// version and a bad `env` is refused.
  @Test
  void updatesTheProjectAndItsMetadata() {
    buildTools.updateProject(null, "watch", ctx);
    var edited = projectRepository.findByIdThrow(project.id());
    assertEquals("Ops", edited.name(), "a null name is unchanged");
    assertEquals("watch", edited.icon());
    assertThrows(ValidationException.class, () -> buildTools.updateProject(null, null, ctx),
        "nothing to change is refused");

    buildTools.updateProjectMetadata(new MetadataPatchDto(Map.of("limit", 5), null, null), ctx);
    var patched = projectRepository.findByIdThrow(project.id());
    assertEquals(5, patched.metadata().get("limit"));
    assertTrue(patched.version() > edited.version(), "a metadata patch moves the version");
    var badEnv = new MetadataPatchDto(Map.of("env", Map.of("bad-name", "x")), null, null);
    assertThrows(ValidationException.class, () -> buildTools.updateProjectMetadata(badEnv, ctx));
  }

  /// Unsetting removes the named scratch pad keys and leaves the rest.
  @Test
  void unsetsScratchPadKeys() {
    var seed = AtomicPatch.empty().withSet(new Document("lock", "run1").append("seen", 3));
    projectService.patchScratchPad(project.id(), seed);

    buildTools.unsetScratchPadKeys(List.of("lock"), ctx);

    assertEquals(new Document("seen", 3), projectRepository.findByIdThrow(project.id()).scratchPad());
  }

  /// Binding to the project replaces the set; an unknown connection is refused.
  @Test
  void bindsConnections() {
    var linear = mkConnection("linear");
    var notion = mkConnection("notion");

    buildTools.updateProjectConnections(List.of(linear.id().toString()), ctx);
    var bound = projectRepository.findByIdThrow(project.id());
    assertEquals(Set.of(linear.id()), bound.mcpConnections());
    buildTools.updateProjectConnections(List.of(notion.id().toString()), ctx);
    var rebound = projectRepository.findByIdThrow(project.id());
    assertEquals(Set.of(notion.id()), rebound.mcpConnections());
    assertTrue(rebound.version() > bound.version(), "a rebind moves the version");
    assertThrows(ValidationException.class,
        () -> buildTools.updateProjectConnections(List.of(new ObjectId().toString()), ctx));
  }

  /// Insert a connection.
  private McpConnection mkConnection(String label) {
    var connection = McpConnection.createWithOAuth(label, label, "https://mcp.%s.test/mcp".formatted(label),
        new ObjectId());
    return mcpConnectionRepository.insert(connection);
  }

  /* Agents */

  /// Create stores the whole design in the chat's project in one write at version 1; each text file becomes an upload
  /// claimed by the agent. A name taken in the project, a blank name or a bad graph is refused.
  @Test
  void createsTheAgentFromTheWholeDesign() {
    var steps = Steps.mkDefault();
    var files = List.of(new TextFile("fetch.py", "print('hi')"));

    var createdId = buildTools.createAgent("Fresh", "Do it.", steps, Map.of("region", "EU"), files,
        ctx).id();
    var created = agentRepository.findByIdThrow(createdId);
    assertEquals(project.id(), created.projectId());
    assertEquals("Fresh", created.name());
    assertEquals("Do it.", created.instructions());
    assertEquals(steps, created.steps());
    assertEquals("EU", created.metadata().get("region"));
    assertEquals(List.of("fetch.py"), created.files().stream().map(Types.Attachment::label).toList());
    assertEquals(1, created.version(), "one write, not create then edits");
    assertEquals(new Owner.Agent(created.id()), findFileUpload(created.id(), "fetch.py").owner());

    var terminalStart = new Steps("aaaa",
        List.of(new Step("aaaa", "Done", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "", List.of())));
    assertAll(
        () -> assertThrows(DuplicateKeyException.class,
            () -> buildTools.createAgent("demo", "x", steps, null, null, ctx)),
        () -> assertThrows(ValidationException.class,
            () -> buildTools.createAgent(" ", "x", steps, null, null, ctx)),
        () -> assertThrows(ValidationException.class,
            () -> buildTools.createAgent("Broken", "x", terminalStart, null, null, ctx)));
    assertEquals(2, agentRepository.findByProjectId(project.id()).size(), "a refused create inserts nothing");
  }

  /// The upload behind an agent file, by its name.
  private Upload findFileUpload(ObjectId agentId, String name) {
    var agent = agentRepository.findByIdThrow(agentId);
    var file = agent.files().stream().filter(f -> f.label().equals(name)).findFirst().orElseThrow();
    return uploadRepository.findById(file.uploadId()).orElseThrow();
  }

  /// A rename lands and moves the revision; a blank name is refused.
  @Test
  void renamesAgent() {
    var id = demo.id().toString();
    buildTools.updateAgent(id, "Demo 2", ctx);
    var renamed = agentRepository.findByIdThrow(demo.id());
    assertEquals("Demo 2", renamed.name());
    assertEquals(2, renamed.version(), "a rename moves the revision");

    assertThrows(ValidationException.class, () -> buildTools.updateAgent(id, " ", ctx));
  }

  /// Removing MCP tools keeps the order of the rest, a name not on the list is ignored, and the revision stays.
  @Test
  void removesAgentToolsKeepingOrder() {
    agentService.addNewMcpTools(demo, List.of("linear_search", "gmail_send", "notion_page"));

    buildTools.removeAgentTools(demo.id().toString(), Set.of("gmail_send", "slack_post"), ctx);

    var updated = agentRepository.findByIdThrow(demo.id());
    assertEquals(List.of("linear_search", "notion_page"), List.copyOf(updated.mcpTools()));
    assertEquals(1, updated.version(), "the tools list is not agent context");
  }

  /// Steps replace takes the remap through to the stranded run.
  @Test
  void stepsReplaceRemapsStrandedRuns() {
    var run = ingest.createRun(demo, "Live case", RunData.empty(), new Origin.ManualOrigin());
    var ids = Steps.mkStepIds(2);
    var replacement = new Steps(ids.get(0), List.of(
        new Step(ids.get(0), "Start", Types.Actor.AGENT, StepGroup.READY, new LinkedHashSet<>(List.of(ids.get(1))), "",
            List.of()),
        new Step(ids.get(1), "Done", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "", List.of())));

    buildTools.updateAgentSteps(demo.id().toString(), replacement, Map.of(run.currentStepId(), ids.get(0)), ctx);

    assertEquals(replacement, agentRepository.findByIdThrow(demo.id()).steps());
    assertEquals(ids.get(0), runRepository.findByIdThrow(run.id()).currentStepId(),
        "the stranded run moved onto its remap target");
  }

  /// Delete takes the agent and its forms with it.
  @Test
  void deletesTheAgent() {
    var fields = List.<Field> of(new Field.Text("customer", "Customer", null, true, null, null, null));
    var form = formService.createForm(project.id(), demo.id(), "Intake", "", fields);

    buildTools.deleteAgent(demo.id().toString(), ctx);

    assertTrue(agentRepository.findById(demo.id()).isEmpty());
    assertTrue(formRepository.findById(form.id()).isEmpty());
  }

  /// saveChatFile copies a chat attachment into the project or one of its agents under the given name; another
  /// project's
  /// agent, another chat's upload and a released one are refused.
  @Test
  void saveChatFileCopiesAnAttachment() {
    var spec = mkFile(tenant, "spec.md", "# Spec");
    projectService.claimChatFiles(project.id(), List.of(spec.uploadId()));
    var foreign = mkFile(tenant, "other.md", "other");
    projectService.claimChatFiles(otherAgent.projectId(), List.of(foreign.uploadId()));
    var released = mkFile(tenant, "old.md", "old");
    var specId = spec.uploadId().toString();

    buildTools.saveChatFile(specId, "spec.md", null, ctx);
    buildTools.saveChatFile(specId, "rules.md", demo.id().toString(), ctx);

    var projectFile = Types.Attachment.findByLabel(projectRepository.findByIdThrow(project.id()).files(), "spec.md");
    assertEquals(new Owner.Project(project.id()), uploadRepository.findByIdThrow(projectFile.uploadId()).owner());
    assertEquals("# Spec", uploadService.readText(projectFile.uploadId()));
    var agentFile = findFileUpload(demo.id(), "rules.md");
    assertEquals(new Owner.Agent(demo.id()), agentFile.owner());
    assertEquals(new Assistant(project.id()), uploadRepository.findByIdThrow(spec.uploadId()).owner());
    var otherAgentId = otherAgent.id().toString();
    assertAll(
        () -> assertThrows(IllegalArgumentException.class,
            () -> buildTools.saveChatFile(specId, "spec.md", otherAgentId, ctx)),
        () -> assertThrows(ValidationException.class,
            () -> buildTools.saveChatFile(foreign.uploadId().toString(), "other.md", null, ctx)),
        () -> assertThrows(ValidationException.class,
            () -> buildTools.saveChatFile(released.uploadId().toString(), "old.md", null, ctx)));
    assertTrue(agentRepository.findByIdThrow(otherAgent.id()).files().isEmpty());
  }

  /// A stored text upload of `tenant` labelled `label`.
  private Attachment mkFile(Tenant tenant, String label, String text) {
    var bytes = text.getBytes(StandardCharsets.UTF_8);
    var upload = uploadService.store("u", new ByteArrayResource(bytes), "text/plain", bytes.length);
    return new Attachment(upload.id(), label);
  }

  /* Prompt */

  /// The snapshot shows an agent's steps, schedule and MCP tools as JSON the update tools read back unchanged.
  @Test
  void snapshotStepsScheduleAndToolsReadBackAsToolInput() {
    var schedule = new Schedule("0 9 * * 1", "Europe/London", true, new Document("region", "EU"), "Weekly", null);
    agentService.updateSchedule(demo.id(), schedule);
    agentService.addNewMcpTools(demo, List.of("linear_search", "gmail_send"));
    var agent = agentRepository.findByIdThrow(demo.id());

    var prompt = templates
        .promptsChatSystem(project, "Op", true, List.of(agent), List.of(), List.of(), List.of(), List.of(), "")
        .render();

    var json = JsonMapper.shared();
    var steps = json.readValue(findLine(prompt, "Steps: "), Steps.class);
    var shown = json.readValue(findLine(prompt, "Schedule: "), Schedule.class);
    var tools = json.readValue(findLine(prompt, "MCP tools: "), String[].class);
    assertEquals(agent.steps(), steps);
    assertEquals(Objects.requireNonNull(agent.schedule()).cron(), shown.cron());
    assertEquals(Objects.requireNonNull(agent.schedule()).data(), shown.data());
    assertEquals(List.of("gmail_send", "linear_search"), List.of(tools));
  }

  /// An agent with no MCP tools shows `(none)`.
  @Test
  void snapshotShowsNoTools() {
    var prompt = templates
        .promptsChatSystem(project, "Op", true, List.of(demo), List.of(), List.of(), List.of(), List.of(), "")
        .render();

    assertEquals("(none)", findLine(prompt, "MCP tools: "));
  }

  /// The rest of the prompt line that starts with `prefix`.
  private static String findLine(String prompt, String prefix) {
    return prompt.lines().filter(l -> l.startsWith(prefix)).findFirst().orElseThrow().substring(prefix.length());
  }
}
