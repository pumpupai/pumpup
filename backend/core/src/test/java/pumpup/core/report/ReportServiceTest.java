package pumpup.core.report;

import module java.base;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.ObjectMapper;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.core.upload.ContentTypes;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.common.Types;
import pumpup.domain.run.EventRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.ObjectStore;

import static org.junit.jupiter.api.Assertions.*;

/// `save` against the in-memory object store and Mongo: a good report and its files become output files with upload
/// ids in its `files` map; a report off the schema, a missing or escaping file, or a name clash is refused before
/// any upload.
@TestPropertySource(properties = {
    "app.agent.sandbox.workspace-path=${java.io.tmpdir}/pumpup-report-test/workspaces",
    "app.agent.sandbox.scratch-path=${java.io.tmpdir}/pumpup-report-test/scratch" })
class ReportServiceTest extends BaseIntegrationTest {

  @Autowired
  ReportService reportService;
  @Autowired
  RunWorkspaceService workspaceService;
  @Autowired
  ObjectStore objectStore;
  @Autowired
  ObjectMapper objectMapper;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunService runService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  EventRepository eventRepository;

  private Project project;
  private Agent agent;
  private Run run;
  private Path root;

  private static final String BLOCKS = """
      [
        {"type": "chart", "id": "by_region", "dataset": "orders",
         "spec": {"data": {"name": "orders"}, "mark": "bar"}},
        {"type": "media", "id": "photo", "src": "photo.png"}
      ]""";

  /// A fresh tenant, project, agent and run, and a workspace holding one report with a dataset and an image.
  @BeforeEach
  void setUp() throws IOException {
    var tenant = authAsAgent();
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Demo"));
    run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    root = workspaceService.prepare(project, agent, run).root();
    Files.write(Files.createDirectories(root.resolve("out/data")).resolve("orders.parquet"), "PAR1".getBytes());
    Files.write(Files.createDirectories(root.resolve("out/media")).resolve("photo.png"), mkPng());
    writeReport("""
        {"orders": "../data/orders.parquet", "photo.png": "../media/photo.png"}""", BLOCKS);
  }

  /// A 1×1 PNG: the upload checks an image's bytes.
  private static byte[] mkPng() throws IOException {
    var out = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
    return out.toByteArray();
  }

  /// Write `out/reports/sales.json` with `files` and `blocks`.
  private void writeReport(String files, String blocks) throws IOException {
    var json = """
        {"version": 1, "title": "Sales", "files": %s, "blocks": %s}""".formatted(files, blocks);
    Files.writeString(Files.createDirectories(root.resolve("out/reports")).resolve("sales.json"), json);
  }

  /// Save the report to OUTPUT against the persisted run.
  private List<Attachment> save(boolean replace) {
    var current = runRepository.findByIdThrow(run.id());
    return reportService.save(agent, current, "out/reports/sales.json", AttachArea.OUTPUT, replace);
  }

  /// The run's event count, to show a refused save recorded nothing.
  private int countEvents() {
    return eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).size();
  }

  /// The report, its dataset and its image become output files, the report first and of the report type; its
  /// `files` map holds their upload ids and its blocks are stored as written.
  @Test
  void aGoodReportAndItsFilesBecomeOutputFiles() {
    var events = countEvents();

    var saved = save(false);

    var labels = saved.stream().map(Types.Attachment::label).toList();
    assertEquals("sales.json", labels.getFirst());
    assertEquals(Set.of("sales.json", "orders.parquet", "photo.png"), Set.copyOf(labels));
    assertEquals(Set.copyOf(saved), Set.copyOf(runRepository.findByIdThrow(run.id()).output().files()));
    assertEquals(events + 1, countEvents(), "one action");
    var report = uploadRepository.findByIdThrow(saved.getFirst().uploadId());
    assertEquals(ContentTypes.REPORT, report.contentType());
    var stored = objectMapper.readTree(objectStore.read(report.objectKey()));
    var byLabel = saved.stream().collect(Collectors.toMap(Types.Attachment::label, a -> a.uploadId().toString()));
    assertEquals(byLabel.get("orders.parquet"), stored.get("files").get("orders").asString());
    assertEquals(byLabel.get("photo.png"), stored.get("files").get("photo.png").asString());
    assertEquals(objectMapper.readTree(BLOCKS), stored.get("blocks"));
    var dataset = uploadRepository.findByIdThrow(new ObjectId(byLabel.get("orders.parquet")));
    assertEquals(ContentTypes.PARQUET, dataset.contentType());
  }

  /// A block off the schema is refused with the schema's errors, before any upload.
  @Test
  void aReportOffTheSchemaIsRefused() throws IOException {
    writeReport("{}", """
        [{"type": "chart", "id": "c", "dataset": "orders"}]""");
    var uploads = uploadRepository.count();

    var refused = assertThrows(IllegalArgumentException.class, () -> save(false));

    assertTrue(refused.getMessage().startsWith("Report not saved:\n"), refused.getMessage());
    assertEquals(uploads, uploadRepository.count(), "refused before any upload");
  }

  /// A file that does not exist, or one outside the workspace, is refused before any upload.
  @Test
  void aMissingOrEscapingFileIsRefused() throws IOException {
    var outside = Files.writeString(Files.createTempFile("pumpup-outside", ".parquet"), "PAR1");
    var uploads = uploadRepository.count();
    var events = countEvents();

    writeReport("""
        {"orders": "../data/missing.parquet"}""", "[]");
    assertThrows(NoSuchFileException.class, () -> save(false));
    writeReport("""
        {"orders": "%s"}""".formatted(outside), "[]");
    var escaping = assertThrows(IllegalArgumentException.class, () -> save(false));

    assertTrue(escaping.getMessage().endsWith("is not a file in your workspace"), escaping.getMessage());
    assertEquals(uploads, uploadRepository.count(), "refused before any upload");
    assertEquals(events, countEvents(), "nothing attached — no event");
    Files.delete(outside);
  }

  /// A file whose name is already an output file is refused without `replace`, before any upload, and replaced with it.
  @Test
  void aNameClashIsRefusedUnlessReplace() {
    save(false);
    var uploads = uploadRepository.count();

    var refused = assertThrows(IllegalArgumentException.class, () -> save(false));
    assertEquals(uploads, uploadRepository.count(), "refused before any upload");
    assertTrue(refused.getMessage().contains("already attached"), refused.getMessage());

    var replaced = save(true);
    assertEquals(Set.copyOf(replaced), Set.copyOf(runRepository.findByIdThrow(run.id()).output().files()));
  }
}
