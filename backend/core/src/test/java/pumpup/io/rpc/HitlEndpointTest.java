package pumpup.io.rpc;

import module java.base;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import org.bson.Document;
import org.bson.types.ObjectId;

import pumpup.BaseIntegrationTest;
import pumpup.Backend;
import pumpup.core.hitl.EventIngestService;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.common.Types;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.RunTypes.Field.DateField;
import pumpup.domain.run.RunTypes.Field.FileField;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.infra.auth.AuthUtils;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.*;

/// Real-HTTP e2e for the `hitl.*` surface: the agent ingests in-process through [EventIngestService]
/// (the hosted-agent path), the human decides over `/rpc`, and the agent's result read flips from
/// pending to decided — with the real `AuthContextFactory`, tenant scoping, and a persisted
/// [pumpup.infra.auth.SpaUserPrincipal] user server-side. The framework smoke test
/// (`RpcSmokeTest`, parked in `obsolete/rpc-example/`) stays domain-free; this one is deliberately domain-coupled.
///
/// Scope is what only the wire can prove — exception→envelope mapping, the project member and owner checks
/// through the dispatcher, DTO/mapper JSON shape, dispatcher-side input validation. The service behaviour
/// underneath lives in `AgentCrudTest` / `RunCrudTest` / `EventSearchTest` / `HumanInputServiceTest`.
// the keep-alive is LiveEndpointTest's — identical properties share one cached context
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.ssl.enabled=false", "jrpc.sse-keep-alive-interval=PT0.2S" })
@Import(HitlEndpointTest.TestBeans.class)
class HitlEndpointTest extends BaseIntegrationTest {

  @Value("${local.server.port}")
  private int port;

  private static final HttpClient http = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).build();

  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventIngestService eventIngestService;
  @Autowired
  EventRepository eventRepository;

  @Autowired
  ProjectRepository projectRepository;

  private Tenant tenant;
  private User user;
  private Project project;
  private Agent demo;

  /// Replaces the production chain on `/rpc/**`: permit-all, but a filter installs the real
  /// `SpaUserPrincipal` Authentication seeded by the running test — so the production
  /// `AuthContextFactory` and tenant scoping operate unchanged server-side.
  @TestConfiguration
  static class TestBeans {
    static final AtomicReference<Authentication> AUTH = new AtomicReference<>();

    /// Precedes the production `@Order(1)` `/rpc` chain.
    @Bean
    @Order(-1)
    SecurityFilterChain testAuthChain(HttpSecurity http) throws Exception {
      var installAuth = new OncePerRequestFilter() {
        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
          AuthUtils.setNewAuthFromEmpty(AUTH.get());
          filterChain.doFilter(request, response);
        }
      };
      return http
          .securityMatcher("/rpc/**")
          .authorizeHttpRequests(a -> a.anyRequest().permitAll())
          .addFilterBefore(installAuth, AuthorizationFilter.class)
          .csrf(c -> c.disable())
          .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
          .build();
    }
  }

  /// Server-side auth is the seeded human; the test thread acts as the agent, so its in-process
  /// ingests are tenant-scoped and carry no user actor — same as the hosted agent will.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    user = userRepository.save(User.create("user_ext", "jane@example.com", "Jane Doe"));
    TestBeans.AUTH.set(AuthUtils.getAuthFromUser(user, tenant));
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, user.id()));
    demo = agentRepository.insert(Agent.create(project.id(), "Demo"));
  }

  /// The round trip the whole stage exists for: ingest → run WAITING → decide → run RUNNING + a
  /// readable result; a re-decide is a 409 and a missing required answer a 400, both as envelopes.
  @Test
  void approvalRoundTripDecidesAndFlipsResult() throws Exception {
    var requestId = postApproval(createRun("Round trip"), "Refund $240");

    var waiting = getOk("/rpc/runs.list?input=%s".formatted(urlEncode("{}")));
    assertThat((String) JsonPath.read(waiting, "$.items[0].status")).as("an open request marks the run waiting")
        .isEqualTo("WAITING");
    assertThat(JsonPath.<Object> read(waiting, "$.items[0].waitingSince")).as("the SLA clock starts").isNotNull();

    assertThat(approvalDecision(requestId)).as("pending before any decision").isEmpty();

    var decided = send(post("/rpc/hitl.decide",
        "{\"requestId\":\"%s\",\"outcome\":{\"type\":\"APPROVE\"}}".formatted(requestId)));
    assertThat(decided.statusCode()).as("body: %s", decided.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(decided.body(), "$.id")).isNotEmpty();

    var ran = getOk("/rpc/runs.list?input=%s".formatted(urlEncode("{}")));
    assertThat((String) JsonPath.read(ran, "$.items[0].status")).as("answering clears the wait").isEqualTo("RUNNING");

    assertThat(approvalDecision(requestId)).as("decided → readable").hasValueSatisfying(decision -> {
      var payload = (Payload.ApprovalDecided) decision.payload();
      assertThat(payload.outcome().type()).isEqualTo(OutcomeType.APPROVE);
      assertThat(payload.authority().subject()).isEqualTo(user.id());
    });

    var again = send(post("/rpc/hitl.decide",
        "{\"requestId\":\"%s\",\"outcome\":{\"type\":\"REJECT\"}}".formatted(requestId)));
    assertThat(again.statusCode()).as("a deliberate re-decide conflicts").isEqualTo(409);
    assertThat(again.body()).contains("\"code\":\"CONFLICT\"");

    // the other translator path off this surface: a rejected answer surfaces as a 400 envelope
    var elicitationId = postElicitation(createRun("Elicit"));
    var provided = send(post("/rpc/hitl.provide",
        "{\"requestId\":\"%s\",\"answers\":{}}".formatted(elicitationId)));
    assertThat(provided.statusCode()).isEqualTo(400);
    assertThat(provided.body()).contains("\"code\":\"BAD_REQUEST\"").contains("incident_date");
  }

  /// A file answer is a nested `{uploadId, label}` object inside the `answers` map — proves the
  /// `Map<String, Object>` binding keeps it structured, and that the upload lands on the run.
  @Test
  void provideWithAFileAnswerClaimsTheUploadOntoTheRun() throws Exception {
    var runId = createRun("Docs");
    var requestId = postFileElicitation(runId);
    var upload = seedUpload(tenant.id());

    var provided = send(post("/rpc/hitl.provide",
        "{\"requestId\":\"%s\",\"answers\":{\"policy_doc\":[{\"uploadId\":\"%s\",\"label\":\"policy.pdf\"}]}}"
            .formatted(requestId, upload.id())));
    assertThat(provided.statusCode()).as("body: %s", provided.body()).isEqualTo(200);

    var detail = getOk("/rpc/runs.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(runId))));
    assertThat(JsonPath.<List<String>> read(detail, "$.working.files[*].uploadId"))
        .containsExactly(upload.id().toHexString());
    assertThat(JsonPath.<List<String>> read(detail, "$.working.files[*].label")).containsExactly("policy.pdf");
  }

  /// The `@RpcUnion` payload rides the wire with exactly one `type` key — guards against Jackson
  /// also serializing the non-component `Payload.type()` accessor next to the discriminator.
  @Test
  void requestPayloadCarriesExactlyOneTypeDiscriminator() throws Exception {
    var requestId = postApproval(createRun("Sign off case"), "Sign off");

    var body = getOk("/rpc/hitl.requestDetail?input=%s"
        .formatted(urlEncode("{\"id\":\"%s\"}".formatted(requestId))));

    assertThat((Boolean) JsonPath.read(body, "$.pending")).isTrue();
    assertThat(body).contains("\"type\":\"ApprovalRequested\"");
    // no recommendation seeded → the discriminator is the only "type" key anywhere in the body
    assertThat(body.split("\"type\":", -1).length - 1)
        .as("exactly one type key; body: %s", body).isEqualTo(1);
  }

  /// The read-only discovery surface serves the seeded case end-to-end (mapper + repo wiring).
  @Test
  void runsAndAgentsReadsServeTheSeededCase() throws Exception {
    var runId = createRun("Seeded case");
    var requestId = postApproval(runId, "Look at this");

    var agents = getOk(
        "/rpc/projects.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(project.id()))));
    assertThat(JsonPath.<List<String>> read(agents, "$.agents[*].name")).containsExactly("Demo");
    String agentId = JsonPath.read(agents, "$.agents[0].id");

    // step ids are opaque and minted per agent, so the run's column is asserted against the graph
    var agent = getOk("/rpc/agents.get?input=%s"
        .formatted(urlEncode("{\"id\":\"%s\"}".formatted(agentId))));
    String initialStep = JsonPath.read(agent, "$.steps.initialStepId");
    assertThat(JsonPath.<List<String>> read(agent, "$.steps.steps[*].label"))
        .containsExactly("Ready", "In Progress", "Complete", "Error");

    var runs = getOk("/rpc/runs.list?input=%s"
        .formatted(urlEncode("{\"agentId\":\"%s\"}".formatted(agentId))));
    assertThat((String) JsonPath.read(runs, "$.items[0].id")).isEqualTo(runId);
    assertThat((String) JsonPath.read(runs, "$.items[0].currentStepId")).isEqualTo(initialStep);

    var detail = getOk("/rpc/runs.get?input=%s"
        .formatted(urlEncode("{\"id\":\"%s\"}".formatted(runId))));
    assertThat(JsonPath.<List<String>> read(detail, "$.openRequests[*].requestId")).containsExactly(requestId);
  }

  /// Agent edits over the RPC wire: a rename onto a case-variant of another name is a 409 envelope, update
  /// renames, and delete is for the project's owner (a member is a 403 envelope) then cascades.
  @Test
  void agentCrudOverTheWire() throws Exception {
    var seeded = Agent.create(project.id(), "Claims Refund v1")
        .withInstructions("Refund under EU rules.");
    var agentId = agentRepository.insert(seeded).id();

    var dup = send(post("/rpc/agents.update", "{\"id\":\"%s\",\"name\":\"DEMO\"}".formatted(agentId)));
    assertThat(dup.statusCode()).isEqualTo(409);
    assertThat(dup.body()).contains("\"code\":\"CONFLICT\"");

    var renamed = send(post("/rpc/agents.update",
        "{\"id\":\"%s\",\"name\":\"Claims Refund (EU)\"}".formatted(agentId)));
    assertThat(renamed.statusCode()).as("body: %s", renamed.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(renamed.body(), "$.name")).isEqualTo("Claims Refund (EU)");
    assertThat((String) JsonPath.read(renamed.body(), "$.instructions")).as("a rename leaves the instructions")
        .isEqualTo("Refund under EU rules.");

    // a member who is not the owner reads the agent; rename and delete are refused
    var mate = mkUser(tenant, "mate");
    projectRepository.save(project.withMembers(Set.of(user.id(), mate.id())));
    TestBeans.AUTH.set(mkUserAuth(mate, Role.MEMBER));
    getOk("/rpc/agents.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(agentId))));
    var noRename = send(post("/rpc/agents.update", "{\"id\":\"%s\",\"name\":\"Mine\"}".formatted(agentId)));
    assertThat(noRename.statusCode()).as("body: %s", noRename.body()).isEqualTo(403);
    var refused = send(post("/rpc/agents.delete", "{\"id\":\"%s\"}".formatted(agentId)));
    assertThat(refused.statusCode()).as("body: %s", refused.body()).isEqualTo(403);
    assertThat(refused.body()).contains("\"code\":\"FORBIDDEN\"");

    TestBeans.AUTH.set(mkUserAuth(user, Role.MEMBER));
    var deleted = send(post("/rpc/agents.delete", "{\"id\":\"%s\"}".formatted(agentId)));
    assertThat(deleted.statusCode()).as("body: %s", deleted.body()).isEqualTo(200);

    var agents = getOk(
        "/rpc/projects.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(project.id()))));
    assertThat(JsonPath.<List<String>> read(agents, "$.agents[*].name")).containsExactly("Demo");
  }

  /// Project procedures over the wire: any org user creates and owns a project, a case-variant name is a 409
  /// envelope,
  /// a partial update, and the owner's delete takes the project's agents with it.
  @Test
  void projectCrudOverTheWire() throws Exception {
    var created = send(post("/rpc/projects.create", "{\"name\":\"Watch hunt\"}"));
    assertThat(created.statusCode()).as("body: %s", created.body()).isEqualTo(200);
    String projectId = JsonPath.read(created.body(), "$.id");
    assertThat((String) JsonPath.read(created.body(), "$.icon")).as("a new project starts at the default icon")
        .isEqualTo(Project.DEFAULT_ICON);

    var dup = send(post("/rpc/projects.create", "{\"name\":\"WATCH hunt\"}"));
    assertThat(dup.statusCode()).isEqualTo(409);
    assertThat(dup.body()).contains("\"code\":\"CONFLICT\"");

    var iconed = send(post("/rpc/projects.update", "{\"id\":\"%s\",\"icon\":\"watch\"}".formatted(projectId)));
    assertThat(iconed.statusCode()).as("body: %s", iconed.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(iconed.body(), "$.name")).as("an omitted name is unchanged")
        .isEqualTo("Watch hunt");
    assertThat((String) JsonPath.read(iconed.body(), "$.icon")).isEqualTo("watch");

    assertThat(JsonPath.<List<String>> read(created.body(), "$.owners")).as("the creator owns the project")
        .containsExactly(user.id().toHexString());
    assertThat(JsonPath.<List<String>> read(created.body(), "$.members")).containsExactly(user.id().toHexString());

    // the owner holds no admin role, and deletes
    var deleted = send(post("/rpc/projects.delete", "{\"id\":\"%s\"}".formatted(project.id())));
    assertThat(deleted.statusCode()).as("body: %s", deleted.body()).isEqualTo(200);

    var projects = getOk("/rpc/projects.list?input=%s".formatted(urlEncode("{}")));
    assertThat(JsonPath.<List<String>> read(projects, "$.items[*].name")).containsExactly("Watch hunt");
    assertThat(JsonPath.<List<String>> read(projects, "$.items[0].agents")).isEmpty();
    assertThat(agentRepository.findById(demo.id())).as("the project's agents go with it").isEmpty();
  }

  /// Project context files over the wire: the owner attaches an upload and detaches it; `projects.get` shows the
  /// file, and a member who is not the owner is refused.
  @Test
  void projectFilesOverTheWire() throws Exception {
    var upload = seedUpload(tenant.id());
    var attach = "{\"id\":\"%s\",\"files\":[{\"uploadId\":\"%s\",\"label\":\"rates.csv\"}]}"
        .formatted(project.id(), upload.id());
    var mate = mkUser(tenant, "mate");
    projectRepository.save(project.withMembers(Set.of(user.id(), mate.id())));
    TestBeans.AUTH.set(mkUserAuth(mate, Role.MEMBER));
    var denied = send(post("/rpc/projects.attachFiles", attach));
    assertThat(denied.statusCode()).as("body: %s", denied.body()).isEqualTo(403);

    TestBeans.AUTH.set(mkUserAuth(user, Role.MEMBER));
    var attached = send(post("/rpc/projects.attachFiles", attach));
    assertThat(attached.statusCode()).as("body: %s", attached.body()).isEqualTo(200);
    var projectInput = urlEncode("{\"id\":\"%s\"}".formatted(project.id()));
    var detail = getOk("/rpc/projects.get?input=%s".formatted(projectInput));
    assertThat(JsonPath.<List<String>> read(detail, "$.files[*].label")).containsExactly("rates.csv");
    assertThat(JsonPath.<List<String>> read(detail, "$.agents[*].name")).contains("Demo");

    var detached = send(post("/rpc/projects.detachFile",
        "{\"id\":\"%s\",\"uploadId\":\"%s\"}".formatted(project.id(), upload.id())));
    assertThat(detached.statusCode()).as("body: %s", detached.body()).isEqualTo(200);
    assertThat(JsonPath.<List<String>> read(detached.body(), "$.files")).isEmpty();
  }

  /// Schedule over the wire: set in-process (the assistant edits schedules), `get` carries it with the
  /// derived slot; the trigger URL's origin rides `system.info`.
  @Test
  void scheduleRoundTripOverTheWire() throws Exception {
    var schedule = new Schedule("0 9 * * *", "America/Los_Angeles", true, new Document("claim", "seed"), "", null);
    agentService.updateSchedule(demo.id(), schedule);

    var got = getOk("/rpc/agents.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(demo.id()))));
    assertThat((String) JsonPath.read(got, "$.schedule.cron")).isEqualTo("0 9 * * *");
    assertThat((String) JsonPath.read(got, "$.schedule.nextFireAt")).startsWith("2024-01-15T17:00");
    var projects = getOk("/rpc/projects.list?input=%s".formatted(urlEncode("{}")));
    assertThat(JsonPath.<List<String>> read(projects, "$.items[0].agents[*].schedule.cron"))
        .as("the project row carries each agent's schedule").containsExactly("0 9 * * *");
    var info = getOk("/rpc/system.info?input=%s".formatted(urlEncode("{}")));
    assertThat((String) JsonPath.read(info, "$.backendDomain")).startsWith("http");
  }

  /// Data submission over the wire: a step template seeded in-process (the assistant edits steps), a new
  /// run compiles it, and one `runs.submitData` carries a human tick and a working data patch back on the detail.
  @Test
  void submitDataOverTheWire() throws Exception {
    var agentId = agentRepository.insert(Agent.create(project.id(), "Checked")).id();

    agentService.updateSteps(agentId, new Steps("aa01", List.of(
        new Step("aa01", "Triage", Types.Actor.AGENT, StepGroup.IN_PROGRESS, new LinkedHashSet<>(List.of("aa02")), "",
            List.of("Verify identity")),
        new Step("aa02", "Done", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "", List.of()))),
        Map.of());

    var run = send(post("/rpc/runs.create",
        "{\"agentId\":\"%s\",\"name\":\"Ticked case\",\"data\":{},\"text\":\"\",\"files\":[]}"
            .formatted(agentId)));
    assertThat(run.statusCode()).as("body: %s", run.body()).isEqualTo(200);
    assertThat((Boolean) JsonPath.read(run.body(), "$.checklist.aa01[0].checked")).isFalse();
    String runId = JsonPath.read(run.body(), "$.id");

    var ticked = send(post("/rpc/runs.submitData", """
        {"id":"%s","checklistTicks":[{"stepId":"aa01","index":0}],
         "dataPatch":{"set":{"k":"v"},"setOnce":{},"unset":[]},
         "description":"adjusted"}""".formatted(runId)));
    assertThat(ticked.statusCode()).as("body: %s", ticked.body()).isEqualTo(200);
    assertThat((Boolean) JsonPath.read(ticked.body(), "$.checklist.aa01[0].checked")).isTrue();
    assertThat((String) JsonPath.read(ticked.body(), "$.checklist.aa01[0].checkedBy")).isEqualTo("HUMAN");
    assertThat((String) JsonPath.read(ticked.body(), "$.working.data.k")).isEqualTo("v");
  }

  /// The run lifecycle over the wire: create with its input (data, text and an uploaded file) → cancel with a reason
  /// (idempotent re-cancel) → resume
  /// back to RUNNING from the same step — each leaving its record on the timeline — then the owner deletes it.
  @Test
  void runLifecycleOverTheWire() throws Exception {
    var agents = getOk(
        "/rpc/projects.get?input=%s".formatted(urlEncode("{\"id\":\"%s\"}".formatted(project.id()))));
    String agentId = JsonPath.read(agents, "$.agents[0].id");

    var upload = seedUpload(tenant.id());
    var created = send(post("/rpc/runs.create", """
        {"agentId":"%s","name":"Wire case","data":{"k":"v"},"text":"Do it today",
         "files":[{"uploadId":"%s","label":"brief.png"}]}""".formatted(agentId, upload.id())));
    assertThat(created.statusCode()).as("body: %s", created.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(created.body(), "$.status")).isEqualTo("RUNNING");
    assertThat((String) JsonPath.read(created.body(), "$.input.data.k")).as("the input lands").isEqualTo("v");
    assertThat((String) JsonPath.read(created.body(), "$.input.text")).isEqualTo("Do it today");
    assertThat(JsonPath.<List<String>> read(created.body(), "$.input.files[*].label")).containsExactly("brief.png");
    String runId = JsonPath.read(created.body(), "$.id");

    var cancelled = send(post("/rpc/runs.cancel",
        "{\"id\":\"%s\",\"reason\":\"wrong customer\"}".formatted(runId)));
    assertThat(cancelled.statusCode()).as("body: %s", cancelled.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(cancelled.body(), "$.status")).isEqualTo("CANCELLED");
    assertThat((String) JsonPath.read(cancelled.body(), "$.stopReason")).isEqualTo("wrong customer");

    var again = send(post("/rpc/runs.cancel", "{\"id\":\"%s\"}".formatted(runId)));
    assertThat(again.statusCode()).as("re-cancel is an idempotent no-op").isEqualTo(200);
    assertThat((String) JsonPath.read(again.body(), "$.stopReason")).isEqualTo("wrong customer");

    var resumed = send(post("/rpc/runs.resume", "{\"id\":\"%s\"}".formatted(runId)));
    assertThat(resumed.statusCode()).as("body: %s", resumed.body()).isEqualTo(200);
    assertThat((String) JsonPath.read(resumed.body(), "$.status")).isEqualTo("RUNNING");
    assertThat((String) JsonPath.read(resumed.body(), "$.stopReason")).isNull();

    var notHalted = send(post("/rpc/runs.resume", "{\"id\":\"%s\"}".formatted(runId)));
    assertThat(notHalted.statusCode()).as("resuming a running run conflicts").isEqualTo(409);

    var events = getOk("/rpc/events.list?input=%s".formatted(urlEncode("{\"runId\":\"%s\"}".formatted(runId))));
    assertThat(JsonPath.<List<String>> read(events, "$.items[*].eventType"))
        .as("one stop despite the re-cancel; the resume note closes the gap — newest first")
        .containsExactly("NOTE", "RUN_STOPPED", "RUN_CREATED");

    // the seeded user owns the project
    var deleted = send(post("/rpc/runs.delete", "{\"id\":\"%s\"}".formatted(runId)));
    assertThat(deleted.statusCode()).as("body: %s", deleted.body()).isEqualTo(200);
  }

  /// The general `events.list` read serves every event type with the typed payload union, grafts the acting
  /// user's display name (an agent row stays null), and input validation fires through the dispatcher.
  @Test
  void eventsListServesAllTypesOverTheWire() throws Exception {
    var runId = createRun("Events case");
    var requestId = postApproval(runId, "Sign here");
    var decided = send(post("/rpc/hitl.decide",
        "{\"requestId\":\"%s\",\"outcome\":{\"type\":\"APPROVE\"}}".formatted(requestId)));
    assertThat(decided.statusCode()).as("body: %s", decided.body()).isEqualTo(200);
    postAction(runId, "did a thing");

    var body = getOk("/rpc/events.list?input=%s".formatted(urlEncode("{}")));
    assertThat(JsonPath.<List<String>> read(body, "$.items[*].eventType"))
        .as("all types surface, newest first")
        .containsExactly("ACTION", "APPROVAL_DECIDED", "APPROVAL_REQUESTED", "RUN_CREATED");
    assertThat((Integer) JsonPath.read(body, "$.total")).isEqualTo(4);
    assertThat((String) JsonPath.read(body, "$.items[1].inResponseTo")).isEqualTo(requestId);
    assertThat(body).as("the typed payload union rides each row").contains("\"type\":\"ApprovalDecided\"");
    assertThat((String) JsonPath.read(body, "$.items[0].actorName"))
        .as("an agent action carries no user actor").isNull();
    assertThat((String) JsonPath.read(body, "$.items[1].actorName"))
        .as("the decided row carries the decider's display name").isEqualTo("Jane Doe");

    var invalid = send(get("/rpc/events.list?input=%s".formatted(urlEncode("{\"pageSize\":0}"))));
    assertThat(invalid.statusCode()).as("body: %s", invalid.body()).isEqualTo(400);
    assertThat(invalid.body()).contains("\"code\":\"BAD_REQUEST\"");
  }

  /// Membership over the wire: a user who is not a member gets a 403 by id and empty lists; the owner sets the
  /// members and hands the project over; an org admin who is not a member is refused, and takes the project over.
  @Test
  void projectMembershipOverTheWire() throws Exception {
    var runId = createRun("Case");
    var mate = mkUser(tenant, "mate");
    var byProject = urlEncode("{\"id\":\"%s\"}".formatted(project.id()));

    TestBeans.AUTH.set(mkUserAuth(mate, Role.MEMBER));
    for (var path : List.of("/rpc/projects.get?input=" + byProject,
        "/rpc/agents.get?input=" + urlEncode("{\"id\":\"%s\"}".formatted(demo.id())),
        "/rpc/runs.get?input=" + urlEncode("{\"id\":\"%s\"}".formatted(runId)),
        "/rpc/runs.list?input=" + urlEncode("{\"projectId\":\"%s\"}".formatted(project.id())),
        "/rpc/events.list?input=" + urlEncode("{\"projectId\":\"%s\"}".formatted(project.id())),
        "/rpc/projects.listMembers?input=" + byProject)) {
      var refused = send(get(path));
      assertThat(refused.statusCode()).as("%s body: %s", path, refused.body()).isEqualTo(403);
    }
    var noRun = send(post("/rpc/runs.create",
        "{\"agentId\":\"%s\",\"name\":\"x\",\"data\":{},\"text\":\"\",\"files\":[]}".formatted(demo.id())));
    assertThat(noRun.statusCode()).as("body: %s", noRun.body()).isEqualTo(403);
    assertThat(JsonPath.<List<Object>> read(getOk("/rpc/projects.list?input=" + urlEncode("{}")), "$.items"))
        .isEmpty();
    assertThat(JsonPath.<List<Object>> read(getOk("/rpc/runs.list?input=" + urlEncode("{}")), "$.items")).isEmpty();
    assertThat((Integer) JsonPath.read(getOk("/rpc/events.list?input=" + urlEncode("{}")), "$.total")).isZero();

    // the owner sees the org's users, adds the mate, and the mate then reads the project but manages nothing
    TestBeans.AUTH.set(mkUserAuth(user, Role.MEMBER));
    var candidates = getOk("/rpc/projects.listCandidates?input=" + byProject);
    assertThat(JsonPath.<List<String>> read(candidates, "$.items[*].name"))
        .containsExactlyInAnyOrder("Jane Doe", "mate user");
    var added = send(post("/rpc/projects.updateMembers",
        "{\"id\":\"%s\",\"members\":[\"%s\",\"%s\"]}".formatted(project.id(), user.id(), mate.id())));
    assertThat(added.statusCode()).as("body: %s", added.body()).isEqualTo(200);
    assertThat(JsonPath.<List<String>> read(added.body(), "$.members"))
        .containsExactlyInAnyOrder(user.id().toHexString(), mate.id().toHexString());

    TestBeans.AUTH.set(mkUserAuth(mate, Role.MEMBER));
    assertThat(
        JsonPath.<List<String>> read(getOk("/rpc/projects.listMembers?input=" + byProject), "$.items[*].email"))
        .containsExactlyInAnyOrder("jane@example.com", "mate@test.dev");
    assertThat(JsonPath.<List<String>> read(getOk("/rpc/runs.list?input=" + urlEncode("{}")), "$.items[*].id"))
        .containsExactly(runId);
    for (var call : List.of(
        post("/rpc/projects.updateMembers", "{\"id\":\"%s\",\"members\":[]}".formatted(project.id())),
        post("/rpc/projects.updateOwners", "{\"id\":\"%s\",\"owners\":[\"%s\"]}".formatted(project.id(), mate.id())),
        post("/rpc/projects.update", "{\"id\":\"%s\",\"name\":\"Mine\"}".formatted(project.id())),
        post("/rpc/runs.delete", "{\"id\":\"%s\"}".formatted(runId)),
        post("/rpc/projects.delete", "{\"id\":\"%s\"}".formatted(project.id())),
        get("/rpc/projects.listCandidates?input=" + byProject))) {
      var refused = send(call);
      assertThat(refused.statusCode()).as("%s body: %s", call.uri(), refused.body()).isEqualTo(403);
    }

    // the owner hands the project over; the old owner stays a member and manages nothing
    TestBeans.AUTH.set(mkUserAuth(user, Role.MEMBER));
    var handed = send(post("/rpc/projects.updateOwners",
        "{\"id\":\"%s\",\"owners\":[\"%s\"]}".formatted(project.id(), mate.id())));
    assertThat(JsonPath.<List<String>> read(handed.body(), "$.owners")).containsExactly(mate.id().toHexString());
    var noLonger = send(post("/rpc/projects.delete", "{\"id\":\"%s\"}".formatted(project.id())));
    assertThat(noLonger.statusCode()).as("body: %s", noLonger.body()).isEqualTo(403);
    getOk("/rpc/projects.get?input=" + byProject);

    // only an org admin takes a project over
    var takeOver = post("/rpc/projects.takeOver", "{\"id\":\"%s\"}".formatted(project.id()));
    TestBeans.AUTH.set(mkUserAuth(mate, Role.MEMBER));
    assertThat(send(takeOver).statusCode()).isEqualTo(403);

    // an org admin who is not a member is refused, sees every project with its owner, and takes one over
    var admin = mkUser(tenant, "admin");
    TestBeans.AUTH.set(mkUserAuth(admin, Role.ADMIN));
    var notMember = send(get("/rpc/runs.get?input=" + urlEncode("{\"id\":\"%s\"}".formatted(runId))));
    assertThat(notMember.statusCode()).as("body: %s", notMember.body()).isEqualTo(403);
    var all = getOk("/rpc/projects.listAll?input=" + urlEncode("{}"));
    assertThat(JsonPath.<List<String>> read(all, "$.items[*].ownerNames[*]")).containsExactly("mate user");
    var taken = send(takeOver);
    assertThat(taken.statusCode()).as("body: %s", taken.body()).isEqualTo(200);
    assertThat(JsonPath.<List<String>> read(taken.body(), "$.owners")).as("the other owners stay")
        .containsExactlyInAnyOrder(mate.id().toHexString(), admin.id().toHexString());
    getOk("/rpc/runs.get?input=" + urlEncode("{\"id\":\"%s\"}".formatted(runId)));
  }

  // ---- helpers --------------------------------------------------------------

  /// Create an explicit run on the `demo` agent; returns the run id (hex). Ingests now require one.
  private String createRun(String name) {
    var run = runService.createRun(demo, name, RunData.empty(), new Origin.ManualOrigin());
    return run.id().toHexString();
  }

  /// Open an approval request on the given run — the in-process hosted-agent path; returns the
  /// request event id (hex).
  private String postApproval(String runId, String summary) {
    var payload = new Payload.ApprovalRequested(summary, Map.of(), List.of(), null);
    return eventIngestService.openRequest(demo, new ObjectId(runId), payload).id().toHexString();
  }

  /// Ingest an agent `action` on the given run (no transition, no governed data).
  private void postAction(String runId, String description) {
    var payload = new Payload.Action(description, new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of());
    eventIngestService.ingest(demo, new ObjectId(runId), Types.Actor.AGENT, payload, null);
  }

  /// Open an elicitation request with one required date field; returns the request event id (hex).
  private String postElicitation(String runId) {
    var field = new DateField("incident_date", "Incident date", null, true, null, null);
    var payload = new Payload.ElicitationRequested("Need details", Map.of(), List.of(), List.of(field), List.of());
    return eventIngestService.openRequest(demo, new ObjectId(runId), payload).id().toHexString();
  }

  /// Open an elicitation request with one required single-file field; returns the request event id (hex).
  private String postFileElicitation(String runId) {
    var field = new FileField("policy_doc", "Signed policy", null, true, false);
    var payload = new Payload.ElicitationRequested("Need the doc", Map.of(), List.of(), List.of(field), List.of());
    return eventIngestService.openRequest(demo, new ObjectId(runId), payload).id().toHexString();
  }

  /// The decision event answering an approval request — empty while pending.
  private Optional<Event> approvalDecision(String requestId) {
    var requestIds = List.of(new ObjectId(requestId));
    var types = List.of(EventType.APPROVAL_DECIDED);
    return eventRepository.findByInResponseToInAndEventTypeIn(requestIds, types).stream().findFirst();
  }

  /// A path on this run's random test port.
  private URI uri(String path) {
    return URI.create("http://localhost:%d%s".formatted(port, path));
  }

  /// A JSON-accepting GET request against `path`.
  private HttpRequest get(String path) {
    return HttpRequest.newBuilder(uri(path)).header("Accept", "application/json").GET().build();
  }

  /// A JSON POST request against `path` carrying `body`.
  private HttpRequest post(String path, String body) {
    return HttpRequest.newBuilder(uri(path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  /// Sends `req` and reads the response body as a string.
  private HttpResponse<String> send(HttpRequest req) throws Exception {
    return http.send(req, HttpResponse.BodyHandlers.ofString());
  }

  /// GET expecting 200; returns the body.
  private String getOk(String path) throws Exception {
    var res = send(get(path));
    assertThat(res.statusCode()).as("body: %s", res.body()).isEqualTo(200);
    return res.body();
  }

  /// URL-encodes a JSON string for use as a query parameter.
  private static String urlEncode(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }
}
