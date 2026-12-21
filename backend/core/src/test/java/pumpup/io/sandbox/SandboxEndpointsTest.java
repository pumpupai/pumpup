package pumpup.io.sandbox;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.agent.RunAgentServiceTest;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.TableService;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.sandbox.SandboxPrincipal;
import pumpup.io.sandbox.SandboxDto.BulkRowsReq;
import pumpup.io.sandbox.SandboxDto.FindReq;
import pumpup.io.sandbox.SandboxDto.SaveReportReq;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo): the sandbox endpoints called as a `Bash` call's container — scoped to the grant's
/// project, refused on a parked run, and `reports.save` publishing the report alone.
class SandboxEndpointsTest extends BaseIntegrationTest {

  @Autowired
  TablesEndpoint tables;
  @Autowired
  ReportsEndpoint reports;
  @Autowired
  TableService tableService;
  @Autowired
  RunWorkspaceService workspaceService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  RunService runService;
  @Autowired
  EventRepository eventRepository;

  private Project project;
  private Agent agent;
  private Run run;

  /// A project with one agent, one run and a `Listings` table; the test thread holds the run's grant.
  @BeforeEach
  void setUp() {
    var tenant = authAsAgent();
    project = projectRepository.insert(Project.create("Watch hunt", Project.DEFAULT_ICON,
        new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Lister"));
    run = runService.createRun(agent, "Week 49", RunData.empty(), new Origin.ManualOrigin());
    tableService.createTable(project.id(), "Listings", "", "listing_id");
    var principal = new SandboxPrincipal(AuthUtils.getPrincipal(), project.id(), run.id(), agent.id());
    AuthUtils.setCurrentAuthExplicitly(new PreAuthenticatedAuthenticationToken(principal, null,
        principal.getAuthorities()));
  }

  /// A write lands and reads back; another project's table of the same tenant is not found.
  @Test
  void tablesStayInTheGrantsProject() {
    var rows = List.of(new Document("listing_id", "a1").append("price", 10));
    tables.upsertRows(new BulkRowsReq("Listings", rows));

    var found = tables.find(new FindReq("Listings", new Document(), new Document(), List.of(), null)).rows();
    assertEquals(List.of(rows.getFirst()), found);

    var other = projectRepository.insert(Project.create("Other", Project.DEFAULT_ICON,
        new ObjectId()));
    tableService.createTable(other.id(), "Secret", "", "id");
    assertThrows(ResourceNotFoundException.class,
        () -> tables.find(new FindReq("Secret", new Document(), new Document(), List.of(), null)));
  }

  /// Writes are refused while the run waits on a gate; reads still pass.
  @Test
  void writesAreRefusedOnAParkedRun() {
    runRepository.save(run.withStatus(Run.Status.WAITING));

    var rows = List.of(new Document("listing_id", "a1"));
    assertThrows(ConflictException.class, () -> tables.insertRows(new BulkRowsReq("Listings", rows)));
    assertDoesNotThrow(() -> tables.find(new FindReq("Listings", new Document(), new Document(), List.of(), null)));
  }

  /// With publish, the report and its image are put on the run, and the report alone goes on the Results page.
  @Test
  void saveWithPublishPublishesTheReportAlone() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    Files.write(Files.createDirectories(root.resolve("out/media")).resolve("photo.png"), RunAgentServiceTest.mkPng());
    Files.writeString(Files.createDirectories(root.resolve("out/reports")).resolve("sales.json"), """
        {"version": 1, "title": "Sales", "files": {"photo.png": "../media/photo.png"},
         "blocks": [{"type": "media", "id": "photo", "src": "photo.png"}]}""");

    var saved = reports.save(new SaveReportReq("out/reports/sales.json", AttachArea.OUTPUT, false, true));

    assertEquals(List.of("output/sales.json", "output/photo.png"), saved.paths());
    var output = runRepository.findByIdThrow(run.id()).output().files();
    assertEquals(List.of(List.of(output.getFirst())), findPublished());
  }

  /// A refused save tells Python why: a missing file and a report that breaks the schema both come back as validation
  /// errors with the reason.
  @Test
  void aRefusedSaveSaysWhy() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    Files.writeString(Files.createDirectories(root.resolve("out/reports")).resolve("bad.json"), """
        {"version": 1, "title": "Bad", "blocks": [{"type": "nope", "id": "x"}]}""");

    var missing = assertThrows(ValidationException.class,
        () -> reports.save(new SaveReportReq("out/reports/gone.json", AttachArea.OUTPUT, false, false)));
    var invalid = assertThrows(ValidationException.class,
        () -> reports.save(new SaveReportReq("out/reports/bad.json", AttachArea.OUTPUT, false, false)));

    assertAll(
        () -> assertTrue(missing.getMessage().contains("not a file in your workspace"), missing.getMessage()),
        () -> assertTrue(invalid.getMessage().startsWith("Report not saved:"), invalid.getMessage()));
  }

  /// The file lists of the run's `results_published` events, oldest first.
  private List<List<Attachment>> findPublished() {
    return eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .map(Event::payload)
        .<List<Attachment>> mapMulti((p, out) -> {
          if (p instanceof Payload.ResultsPublished(var files))
            out.accept(files);
        })
        .toList();
  }
}
