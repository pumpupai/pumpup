package pumpup.core.agent.sandbox;

import module java.base;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;

import pumpup.BaseIntegrationTest;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.upload.UploadService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.ObjectStore;

import static org.junit.jupiter.api.Assertions.*;

/// The workspace against the in-memory object store + Mongo: `prepare` materialises run attachments and agent files
/// by label, leaves an unchanged file alone, rewrites a replaced one, and drops a detached one; `attach`
/// turns named workspace files into run attachments at once, replacing a same-named one, and refuses an untyped or
/// disallowed file or a symlink out of the workspace; `sweep` (TTL zeroed here) removes finished and orphaned dirs and
/// keeps live ones — on paths of its
/// own, or the sweep would take a running dev server's workspaces with it.
@TestPropertySource(properties = {
    "app.agent.workspace-ttl=PT0S",
    "app.agent.sandbox.workspace-path=${java.io.tmpdir}/pumpup-workspace-test/workspaces",
    "app.agent.sandbox.scratch-path=${java.io.tmpdir}/pumpup-workspace-test/scratch" })
class RunWorkspaceServiceTest extends BaseIntegrationTest {

  @Autowired
  RunWorkspaceService workspaceService;
  @Autowired
  UploadService uploadService;
  @Autowired
  ObjectStore objectStore;
  @Autowired
  EventIngestService ingest;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  ProjectService projectService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  EventRepository eventRepository;

  private Tenant tenant;
  private Project project;
  private Agent agent;
  private Run run;

  /// A fresh tenant, project, agent and run to work the workspace of.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Demo"));
    run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
  }

  static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

  /// Store `text` as a text/plain upload.
  private Upload store(String text) {
    return storeBytes(text.getBytes(StandardCharsets.UTF_8), "text/plain");
  }

  /// Store `text` wrapped in a docx — binary, so extraction writes a sibling the mirror picks up.
  private Upload storeDocx(String text) throws IOException {
    return storeBytes(mkDocxBytes(text), DOCX);
  }

  /// A one-paragraph docx carrying `text`.
  private static byte[] mkDocxBytes(String text) throws IOException {
    try (var doc = new XWPFDocument()) {
      doc.createParagraph().createRun().setText(text);
      var out = new ByteArrayOutputStream();
      doc.write(out);
      return out.toByteArray();
    }
  }

  /// Store `bytes` under `contentType`.
  private Upload storeBytes(byte[] bytes, String contentType) {
    return uploadService.store("test-user", new ByteArrayResource(bytes), contentType, bytes.length);
  }

  /// Attach `upload` to the run under `label` via an agent action.
  private void attach(Upload upload, String label) {
    var payload = new Payload.Action("attached", new Document(), WorkingPatch.empty(),
        new OutputPatch(Types.MetadataPatch.empty(), List.of(new Attachment(upload.id(), label)), List.of(), null),
        List.of());
    ingest.ingest(agent, run.id(), Types.Actor.AGENT, payload, null);
  }

  /// The run, agent and project as currently persisted.
  private RunWorkspaceService.Workspace prepare() {
    return workspaceService.prepare(projectRepository.findByIdThrow(project.id()),
        agentRepository.findByIdThrow(agent.id()), runRepository.findByIdThrow(run.id()));
  }

  /// Attach workspace `paths` against the persisted run, then reload it.
  private Run runAttach(boolean replace, String... paths) {
    return runAttach(AttachArea.OUTPUT, replace, paths);
  }

  /// Attach workspace `paths` to `area` against the persisted run, then reload it.
  private Run runAttach(AttachArea area, boolean replace, String... paths) {
    workspaceService.attach(agent, runRepository.findByIdThrow(run.id()), List.of(paths), area, replace);
    return runRepository.findByIdThrow(run.id());
  }

  /// The run's event count, to show a refused call recorded nothing.
  private int countEvents() {
    return eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).size();
  }

  /// The upload behind the run's attachment `label`.
  private Upload uploadOf(Run reloaded, String label) {
    var attachment = reloaded.output().files().stream().filter(a -> a.label().equals(label)).findFirst().orElseThrow();
    return uploadRepository.findByIdThrow(attachment.uploadId());
  }

  /// Inputs count against the run's workspace cap: `prepare` refuses a set that cannot fit before syncing any of it.
  @Test
  void prepareRefusesInputsOverTheWorkspaceCap() {
    // sizes on the records are all the check reads; no blob exists behind them
    attach(mkUnstoredUpload(300 << 20), "a.bin");
    attach(mkUnstoredUpload(300 << 20), "b.bin");
    var reloaded = runRepository.findByIdThrow(run.id());

    var refused = assertThrows(IllegalStateException.class, () -> workspaceService.prepare(project, agent, reloaded));

    assertEquals("Run files total 600 MB, over the 512 MB workspace cap: detach files and resume",
        refused.getMessage());
  }

  /// A project file counts against the same cap.
  @Test
  void prepareCountsProjectFilesAgainstTheWorkspaceCap() {
    attach(mkUnstoredUpload(300 << 20), "a.bin");
    var shared = mkUnstoredUpload(300 << 20);
    projectService.attachFiles(project.id(), List.of(new Attachment(shared.id(), "shared.bin")));

    assertThrows(IllegalStateException.class, this::prepare);
  }

  /// A READY upload record of `size` bytes with no object in the bucket.
  private Upload mkUnstoredUpload(long size) {
    var upload = Upload.create("test-user", "application/octet-stream", size, "AAAAAA==",
        "uploads/never-written", Instant.now().plus(Duration.ofHours(1)));
    return uploadRepository.insert(upload);
  }

  /// `prepare` materialises both run attachments and agent files under their own dirs, named by label.
  @Test
  void prepareMaterialisesAttachmentsAndAgentFilesByLabel() throws IOException {
    var brief = store("the brief");
    attach(brief, "brief.txt");
    var spec = store("the spec");
    agentService.attachFiles(agent.id(), List.of(new Attachment(spec.id(), "spec.md")));

    var ws = prepare();

    assertEquals(ws.root().getFileName().toString(), run.id().toString(), "run dir named by run id");
    assertEquals("the brief", Files.readString(ws.root().resolve("output/brief.txt")));
    assertEquals("the spec", Files.readString(ws.root().resolve("agent/spec.md")));
    assertEquals(List.of(
        new RunWorkspaceService.WorkspaceFile("output/brief.txt", 9),
        new RunWorkspaceService.WorkspaceFile("agent/spec.md", 8)), ws.files());
  }

  /// A repeat `prepare` skips a file, and its `extracted/` mirror, whose crc32c is unchanged; a same-label
  /// replacement rewrites both.
  @Test
  void anUnchangedFileIsLeftAloneAndAReplacedOneIsRewritten() throws IOException {
    var v1 = store("version one");
    attach(v1, "report.txt");
    var docx1 = storeDocx("docx one");
    attach(docx1, "report.docx");
    var ws = prepare();
    var file = ws.root().resolve("output/report.txt");
    var mirror = ws.root().resolve("extracted/output/report.docx.txt");
    var written = Files.getLastModifiedTime(file);
    var mirrorWritten = Files.getLastModifiedTime(mirror);

    prepare();
    assertEquals(written, Files.getLastModifiedTime(file), "matching crc32c — not re-fetched");
    assertEquals(mirrorWritten, Files.getLastModifiedTime(mirror), "matching crc32c — not re-fetched");

    // same label, new upload: the entry is replaced and the file and mirror follow
    var v2 = store("version two");
    attach(v2, "report.txt");
    var docx2 = storeDocx("docx two");
    attach(docx2, "report.docx");
    var ws2 = prepare();
    assertEquals("version two", Files.readString(file));
    assertTrue(Files.readString(mirror).contains("docx two"), "mirror follows the replaced upload");
    assertTrue(ws2.files().contains(new RunWorkspaceService.WorkspaceFile("output/report.txt", 11)),
        ws2.files().toString());
  }

  /// Detaching an agent file removes its materialised copy and `extracted/` mirror and drops it from the listing.
  @Test
  void aDetachedAgentFileIsRemoved() throws IOException {
    var spec = storeDocx("the spec");
    agentService.attachFiles(agent.id(), List.of(new Attachment(spec.id(), "spec.docx")));
    var ws = prepare();
    var copy = ws.root().resolve("agent/spec.docx");
    var mirror = ws.root().resolve("extracted/agent/spec.docx.txt");
    assertTrue(Files.exists(copy));
    assertTrue(Files.exists(mirror));

    agentService.detachFile(agent.id(), spec.id());
    var ws2 = prepare();

    assertFalse(Files.exists(copy));
    assertFalse(Files.exists(mirror), "unlisted mirror file deleted with its entry");
    assertTrue(ws2.files().isEmpty());
  }

  /// A project file is materialised under `project/` with its `extracted/` mirror, and both go when it is detached.
  @Test
  void aProjectFileIsSyncedAndRemovedWhenDetached() throws IOException {
    var rules = storeDocx("the house rules");
    projectService.attachFiles(project.id(), List.of(new Attachment(rules.id(), "rules.docx")));
    var ws = prepare();
    var copy = ws.root().resolve("project/rules.docx");
    var mirror = ws.root().resolve("extracted/project/rules.docx.txt");
    assertTrue(Files.exists(copy));
    assertTrue(Files.readString(mirror).contains("the house rules"));

    projectService.detachFile(project.id(), rules.id());
    var ws2 = prepare();

    assertFalse(Files.exists(copy));
    assertFalse(Files.exists(mirror));
    assertTrue(ws2.files().isEmpty());
  }

  /// The listing holds the run files, then the agent file, then the scratch file; files under `results/` and
  /// `extracted/` are counted, not listed.
  @Test
  void theListingPutsRunFilesFirstAndCountsMcpAndExtracted() throws IOException {
    var brief = store("the brief");
    var input = new RunData(new Document(), List.of(new Attachment(brief.id(), "brief.txt")), "");
    run = runService.createRun(agent, "With input", input, new Origin.ManualOrigin());
    var report = storeDocx("the report");
    attach(report, "report.docx");
    var spec = store("the spec");
    agentService.attachFiles(agent.id(), List.of(new Attachment(spec.id(), "spec.md")));
    var ws = prepare();
    // sorts before output/ and agent/ by path, so only the listing's own order puts it last
    Files.writeString(ws.root().resolve("notes.md"), "hello");
    Files.writeString(ws.root().resolve("results/linear_list_1.json"), "[]");

    var ws2 = prepare();

    var paths = ws2.files().stream().map(RunWorkspaceService.WorkspaceFile::path).toList();
    assertEquals(List.of("input/brief.txt", "output/report.docx", "agent/spec.md", "notes.md"), paths);
    assertTrue(Files.exists(ws2.root().resolve("extracted/output/report.docx.txt")));
    assertEquals(1, ws2.resultFiles());
    assertEquals(1, ws2.extractedCopies());
  }

  /// The `extracted/` mirror exists only for a file whose extraction succeeded — not for plain text or a failure.
  @Test
  void extractedMirrorAppearsOnlyForSuccessfulExtraction() throws IOException {
    var brief = storeDocx("quarterly brief");
    attach(brief, "brief.docx");
    var plain = store("already text");
    attach(plain, "notes.txt");
    var broken = storeBytes("PK\003\004 corrupt zip, not a real docx".getBytes(StandardCharsets.UTF_8), DOCX);
    attach(broken, "broken.docx");
    var spec = storeDocx("the spec");
    agentService.attachFiles(agent.id(), List.of(new Attachment(spec.id(), "spec.docx")));

    var ws = prepare();

    assertTrue(Files.readString(ws.root().resolve("extracted/output/brief.docx.txt")).contains("quarterly brief"));
    assertTrue(Files.readString(ws.root().resolve("extracted/agent/spec.docx.txt")).contains("the spec"));
    assertFalse(Files.exists(ws.root().resolve("extracted/output/notes.txt.txt")), "text skip — no mirror");
    assertFalse(Files.exists(ws.root().resolve("extracted/output/broken.docx.txt")), "failed — no mirror");
  }

  /// `attach` uploads each named file, types it by extension, records one AGENT action, and syncs the copies and
  /// their extracted text into `output/` at once; the originals stay.
  @Test
  void attachTurnsWorkspaceFilesIntoRunAttachments() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("report.md"), "# Report");
    var drafts = Files.createDirectories(root.resolve("drafts"));
    Files.write(drafts.resolve("spec.docx"), mkDocxBytes("the spec"));

    var reloaded = runAttach(false, "report.md", "drafts/spec.docx");

    var report = uploadOf(reloaded, "report.md");
    var spec = uploadOf(reloaded, "spec.docx");
    assertEquals("text/markdown", report.contentType(), "typed by extension — our overlay, not MediaTypeFactory");
    assertEquals(DOCX, spec.contentType());
    assertEquals("# Report", new String(objectStore.read(report.objectKey()), StandardCharsets.UTF_8));
    assertEquals(run.id(), assertInstanceOf(Owner.Run.class, report.owner()).runId());
    var last = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    assertEquals(Types.Actor.AGENT, last.source());
    var action = assertInstanceOf(Payload.Action.class, last.payload());
    assertEquals("Attached 2 file(s)", action.description());
    assertEquals(List.of(new Attachment(report.id(), "report.md"), new Attachment(spec.id(), "spec.docx")),
        action.output().addFiles());
    // on disk at once, before any prepare; the originals untouched
    assertEquals("# Report", Files.readString(root.resolve("output/report.md")));
    assertTrue(Files.readString(root.resolve("extracted/output/spec.docx.txt")).contains("the spec"));
    assertTrue(Files.exists(root.resolve("report.md")));
    assertTrue(Files.exists(drafts.resolve("spec.docx")));
  }

  /// `prepare` syncs the run's input, working and output files to their own dirs, listed in that order.
  @Test
  void prepareSyncsTheThreeAreasToTheirOwnDirs() throws IOException {
    var brief = store("the brief");
    var input = new RunData(new Document(), List.of(new Attachment(brief.id(), "brief.txt")), "");
    run = runService.createRun(agent, "With input", input, new Origin.ManualOrigin());
    var notes = store("notes");
    var working = new WorkingPatch(Types.MetadataPatch.empty(), List.of(new Attachment(notes.id(), "notes.txt")));
    var payload = new Payload.Action("noted", new Document(), working, OutputPatch.empty(), List.of());
    ingest.ingest(agent, run.id(), Types.Actor.AGENT, payload, null);
    var result = store("result");
    attach(result, "result.txt");

    var ws = prepare();

    assertEquals("the brief", Files.readString(ws.root().resolve("input/brief.txt")));
    assertEquals("notes", Files.readString(ws.root().resolve("working/notes.txt")));
    assertEquals("result", Files.readString(ws.root().resolve("output/result.txt")));
    assertEquals(List.of(
        new RunWorkspaceService.WorkspaceFile("input/brief.txt", 9),
        new RunWorkspaceService.WorkspaceFile("working/notes.txt", 5),
        new RunWorkspaceService.WorkspaceFile("output/result.txt", 6)), ws.files());
  }

  /// `attach` to WORKING puts the file in the run's working files and under `working/`, not in output.
  @Test
  void attachToWorkingPutsTheFileInWorking() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("draft.md"), "draft");

    var reloaded = runAttach(AttachArea.WORKING, false, "draft.md");

    assertEquals(List.of("draft.md"), reloaded.working().files().stream().map(Types.Attachment::label).toList());
    assertTrue(reloaded.output().files().isEmpty());
    assertEquals("draft", Files.readString(root.resolve("working/draft.md")));
    var last = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    var action = assertInstanceOf(Payload.Action.class, last.payload());
    assertEquals("Attached 1 file(s)", action.description());
  }

  /// Publishing `working/<name>` moves the file to output with the same upload id, still claimed, and both dirs
  /// follow at once.
  @Test
  void publishingAWorkingFileMovesItWithItsUpload() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("report.md"), "# Report");
    var attached = runAttach(AttachArea.WORKING, false, "report.md").working().files().getFirst();
    var uploads = uploadRepository.count();

    var reloaded = runAttach(AttachArea.OUTPUT, false, "working/report.md");

    assertEquals(List.of(attached), reloaded.output().files(), "same upload id");
    assertTrue(reloaded.working().files().isEmpty(), "a name is in one area at a time");
    assertEquals(uploads, uploadRepository.count(), "no second upload");
    assertEquals(run.id(),
        assertInstanceOf(Owner.Run.class, uploadRepository.findByIdThrow(attached.uploadId()).owner()).runId());
    assertEquals("# Report", Files.readString(root.resolve("output/report.md")));
    assertFalse(Files.exists(root.resolve("working/report.md")));
  }

  /// A new file with the name of a published file is refused for WORKING without `replace`; the output file stays.
  @Test
  void aNewFileWithTheNameOfAFileInTheOtherAreaIsRefused() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("report.md"), "final");
    var published = runAttach(AttachArea.OUTPUT, false, "report.md").output().files();
    Files.writeString(root.resolve("report.md"), "draft");

    var refused = assertThrows(IllegalArgumentException.class,
        () -> runAttach(AttachArea.WORKING, false, "report.md"));

    assertEquals("report.md already attached; rename, or pass replace: true", refused.getMessage());
    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals(published, reloaded.output().files());
    assertTrue(reloaded.working().files().isEmpty());
  }

  /// Re-attaching a same-named file with `replace` replaces the attachment and its copy, and releases the displaced
  /// upload.
  @Test
  void reattachingASameNamedFileReplacesTheAttachmentAndReleasesTheOldUpload() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("report.md"), "v1");
    var v1 = uploadOf(runAttach(false, "report.md"), "report.md");

    Files.writeString(root.resolve("report.md"), "v2");
    var reloaded = runAttach(true, "report.md");

    var v2 = uploadOf(reloaded, "report.md");
    assertNotEquals(v1.id(), v2.id());
    assertEquals(1, reloaded.output().files().size(), "one entry per label");
    var released = uploadRepository.findByIdThrow(v1.id());
    assertNull(released.owner(), "displaced upload released back to orphan");
    assertNotNull(released.expiresAt());
    assertEquals("v2", Files.readString(root.resolve("output/report.md")));
  }

  /// Re-attaching a name already attached without `replace` is refused before any upload; the first stays attached.
  @Test
  void reattachingWithoutReplaceIsRefusedAndKeepsTheFirstUpload() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("report.md"), "v1");
    var v1 = uploadOf(runAttach(false, "report.md"), "report.md");
    Files.writeString(root.resolve("report.md"), "v2");
    var events = countEvents();
    var uploads = uploadRepository.count();

    var refused = assertThrows(IllegalArgumentException.class, () -> runAttach(false, "report.md"));

    assertEquals("report.md already attached; rename, or pass replace: true", refused.getMessage());
    assertEquals(List.of(new Attachment(v1.id(), "report.md")), runRepository.findByIdThrow(run.id()).output().files());
    assertEquals(events, countEvents(), "nothing attached — no event");
    assertEquals(uploads, uploadRepository.count(), "refused before any upload");
    assertEquals("v1", Files.readString(root.resolve("output/report.md")));
  }

  /// Two files with one name in a call are refused before any upload, even with `replace`: the label is the name.
  @Test
  void twoFilesWithOneNameInACallAreRefused() throws IOException {
    var root = prepare().root();
    Files.writeString(Files.createDirectories(root.resolve("a")).resolve("1.md"), "a");
    Files.writeString(Files.createDirectories(root.resolve("b")).resolve("1.md"), "b");
    var events = countEvents();
    var uploads = uploadRepository.count();

    var refused = assertThrows(IllegalArgumentException.class, () -> runAttach(true, "a/1.md", "b/1.md"));

    assertEquals("1.md named more than once; copy them to distinct names first", refused.getMessage());
    assertTrue(runRepository.findByIdThrow(run.id()).output().files().isEmpty());
    assertEquals(events, countEvents(), "nothing attached — no event");
    assertEquals(uploads, uploadRepository.count(), "refused before any upload");
  }

  /// A file of an unknown type (no extension) or a disallowed one (`store` rejects it) is refused, and nothing is
  /// attached or recorded.
  @Test
  void aFileOfAnUnknownOrDisallowedTypeIsRefused() throws IOException {
    var root = prepare().root();
    Files.writeString(root.resolve("noext"), "untyped");
    Files.writeString(root.resolve("blob.bin"), "binary");
    var events = countEvents();

    var untyped = assertThrows(IllegalArgumentException.class, () -> runAttach(false, "noext"));
    assertThrows(RuntimeException.class, () -> runAttach(false, "blob.bin"));

    assertEquals("noext has no known content type", untyped.getMessage());
    assertTrue(runRepository.findByIdThrow(run.id()).output().files().isEmpty());
    assertEquals(events, countEvents(), "nothing attached — no event");
  }

  /// A symlink out of the workspace is refused, planted as the file or as a parent dir: the JVM can read paths the
  /// sandbox cannot.
  @Test
  void aSymlinkOutOfTheWorkspaceIsRefused() throws IOException {
    var root = prepare().root();
    var outsideDir = Files.createTempDirectory("pumpup-outside");
    var outside = Files.writeString(outsideDir.resolve("secret.md"), "secret");
    Files.createSymbolicLink(root.resolve("leak.md"), outside);
    Files.createSymbolicLink(root.resolve("linked"), outsideDir);
    var events = countEvents();

    var file = assertThrows(IllegalArgumentException.class, () -> runAttach(false, "leak.md"));
    var parent = assertThrows(IllegalArgumentException.class, () -> runAttach(false, "linked/secret.md"));

    assertEquals("leak.md is not a file in your workspace", file.getMessage());
    assertEquals("linked/secret.md is not a file in your workspace", parent.getMessage());
    assertTrue(runRepository.findByIdThrow(run.id()).output().files().isEmpty());
    assertEquals(events, countEvents(), "nothing attached — no event");
    Files.delete(outside);
    Files.delete(outsideDir);
  }

  /// `sweep` drops a finished run's workspace and scratch dirs past its TTL and an orphaned dir, but leaves a live
  /// run's alone.
  @Test
  void sweepDropsFinishedAndOrphanedWorkspacesAndKeepsLiveOnes() throws IOException {
    var live = prepare();
    var finishedRun = runService.createRun(agent, "Done case", RunData.empty(), new Origin.ManualOrigin());
    var finished = workspaceService.prepare(project, agent, finishedRun);
    ingest.stopRun(finishedRun.id(), Run.Status.CANCELLED, "no longer needed");
    var orphan = Files.createDirectories(live.root().resolveSibling(new ObjectId().toString()));

    SecurityContextHolder.clearContext();
    workspaceService.sweep();

    assertTrue(Files.isDirectory(live.root()), "a live run keeps its workspace");
    assertTrue(Files.isDirectory(live.scratch()), "and its scratch");
    assertFalse(Files.exists(finished.root()), "finished past the TTL — gone");
    assertFalse(Files.exists(finished.scratch()), "scratch with it");
    assertFalse(Files.exists(orphan), "no run behind it — gone");
  }
}
