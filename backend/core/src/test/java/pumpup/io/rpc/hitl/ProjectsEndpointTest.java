package pumpup.io.rpc.hitl;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;

import pumpup.BaseIntegrationTest;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload.ResultsPublished;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.io.rpc.dto.ProjectDto.ProjectConnectionInput;
import pumpup.io.rpc.dto.ProjectDto.ResultRow;
import pumpup.io.rpc.dto.ProjectDto.ResultsInput;

import static org.junit.jupiter.api.Assertions.*;

/// `projects.addConnection` and `projects.removeConnection` from the project's Connections page: the owner may, a
/// member may not. `projects.results`: the project's published files, newest first, by agent and date.
class ProjectsEndpointTest extends BaseIntegrationTest {

  @Autowired
  ProjectsEndpoint endpoint;
  @Autowired
  ProjectService projectService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventRepository eventRepository;

  private static final Instant DAY1 = Instant.parse("2026-11-01T10:00:00Z");
  private static final Instant DAY2 = Instant.parse("2026-11-02T10:00:00Z");
  private static final Instant DAY3 = Instant.parse("2026-11-03T10:00:00Z");

  private Tenant tenant;
  private User owner;
  private User member;
  private Project project;
  private McpConnection linear;
  private McpConnection notion;

  /// One project made by `owner` with `member` added, and two connections in the tenant.
  @BeforeEach
  void setUp() {
    tenant = mkTenant("org_test", "Test Org");
    owner = mkUser(tenant, "owner");
    member = mkUser(tenant, "member");
    setUserAuth(owner, Role.MEMBER);
    var created = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
    project = projectService.updateMembers(created.id(), Set.of(owner.id(), member.id()));
    linear = seedConnection(tenant.id(), "linear");
    notion = seedConnection(tenant.id(), "notion");
  }

  /// The owner adds two connections and removes one: each call changes only its own id.
  @Test
  void ownerAddsAndRemovesOneConnection() {
    endpoint.addConnection(new ProjectConnectionInput(project.id(), linear.id()));
    var added = endpoint.addConnection(new ProjectConnectionInput(project.id(), notion.id()));
    assertEquals(Set.of(linear.id(), notion.id()), added.mcpConnections());

    var removed = endpoint.removeConnection(new ProjectConnectionInput(project.id(), linear.id()));
    assertEquals(Set.of(notion.id()), removed.mcpConnections());
  }

  /// A member who is not the owner is refused, and the binding stays as it was.
  @Test
  void memberCannotChangeTheConnections() {
    setUserAuth(member, Role.MEMBER);
    var input = new ProjectConnectionInput(project.id(), linear.id());
    assertThrows(AccessDeniedException.class, () -> endpoint.addConnection(input));
    assertThrows(AccessDeniedException.class, () -> endpoint.removeConnection(input));
    assertEquals(Set.of(), projectRepository.findByIdThrow(project.id()).mcpConnections());
  }

  /// Results come newest publish first, a row per file, with the agent's and the run's names; another project's
  /// results are left out.
  @Test
  void resultsListTheProjectsPublishedFilesNewestFirst() {
    var agent = mkAgent(project, "Invoices");
    var run = runService.createRun(agent, "March", RunData.empty(), new Origin.ManualOrigin());
    var report = seedUpload(tenant.id());
    var summary = seedUpload(tenant.id());
    var photo = seedUpload(tenant.id());
    seedPublish(run, DAY1, new Attachment(report.id(), "report.json"));
    seedPublish(run, DAY2, new Attachment(summary.id(), "summary.md"), new Attachment(photo.id(), "photo.png"));
    var other = projectService.createProject("Other", Project.DEFAULT_ICON, "", new Document(), List.of());
    var otherRun = runService.createRun(mkAgent(other, "Other"), "x", RunData.empty(), new Origin.ManualOrigin());
    seedPublish(otherRun, DAY3, new Attachment(seedUpload(tenant.id()).id(), "other.md"));

    var page = endpoint.results(new ResultsInput(project.id(), null, null, null, 0));

    assertEquals(List.of("summary.md", "photo.png", "report.json"),
        page.items().stream().map(ResultRow::label).toList());
    assertEquals(2, page.total());
    var first = page.items().getFirst();
    assertEquals(summary.id(), first.file().id());
    assertEquals("Invoices", first.agentName());
    assertEquals("March", first.runName());
    assertEquals(DAY2, first.publishedAt());
  }

  /// The agent filter keeps that agent's results, and `[from, to)` keeps the publishes in it.
  @Test
  void resultsFilterByAgentAndDate() {
    var invoices = runService.createRun(mkAgent(project, "Invoices"), "a", RunData.empty(), new Origin.ManualOrigin());
    var claims = runService.createRun(mkAgent(project, "Claims"), "b", RunData.empty(), new Origin.ManualOrigin());
    seedPublish(invoices, DAY1, new Attachment(seedUpload(tenant.id()).id(), "day1.md"));
    seedPublish(claims, DAY2, new Attachment(seedUpload(tenant.id()).id(), "day2.md"));
    seedPublish(invoices, DAY3, new Attachment(seedUpload(tenant.id()).id(), "day3.md"));

    var byAgent = endpoint.results(new ResultsInput(project.id(), invoices.agentId(), null, null, 0));
    assertEquals(List.of("day3.md", "day1.md"), byAgent.items().stream().map(ResultRow::label).toList());
    var byDate = endpoint.results(new ResultsInput(project.id(), null, DAY2, DAY3, 0));
    assertEquals(List.of("day2.md"), byDate.items().stream().map(ResultRow::label).toList());
  }

  /// A file whose upload is gone (replaced or removed on the run) is left out; the rest of its publish stays.
  @Test
  void resultsLeaveOutAFileWhoseUploadIsGone() {
    var run = runService.createRun(mkAgent(project, "Invoices"), "a", RunData.empty(), new Origin.ManualOrigin());
    var kept = seedUpload(tenant.id());
    seedPublish(run, DAY1, new Attachment(kept.id(), "kept.md"), new Attachment(new ObjectId(), "gone.md"));

    var page = endpoint.results(new ResultsInput(project.id(), null, null, null, 0));

    assertEquals(List.of("kept.md"), page.items().stream().map(ResultRow::label).toList());
  }

  /// A user who is not a member of the project is refused.
  @Test
  void resultsRefuseANonMember() {
    var outsider = mkUser(tenant, "outsider");
    setUserAuth(outsider, Role.MEMBER);
    assertThrows(AccessDeniedException.class,
        () -> endpoint.results(new ResultsInput(project.id(), null, null, null, 0)));
  }

  /// An agent named `name` in `p`, with the default steps.
  private Agent mkAgent(Project p, String name) {
    return agentService.createAgent(p.id(), name, "", Steps.mkDefault(), new Document(), List.of());
  }

  /// A `results_published` event on `run` listing `files`, stamped `at`: the id is set, so the insert keeps the time.
  private void seedPublish(Run run, Instant at, Attachment... files) {
    var event = Event.of(run.projectId(), run.agentId(), run.id(), Types.Actor.AGENT, Types.Actor.AGENT,
        new ResultsPublished(List.of(files)));
    eventRepository.insert(event.withId(new ObjectId()).withTimestamp(at));
  }

  /// A `PENDING` connection row in `tenant` — binding reads only its id and tenant.
  private McpConnection seedConnection(ObjectId tenant, String label) {
    var connection = McpConnection.createWithOAuth(label, label, "https://mcp.%s.test/mcp".formatted(label),
        new ObjectId());
    return mcpConnectionRepository.insert(connection);
  }
}
