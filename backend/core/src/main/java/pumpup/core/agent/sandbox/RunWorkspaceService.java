package pumpup.core.agent.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;

import pumpup.core.hitl.EventIngestService;
import pumpup.core.upload.ContentTypes;
import pumpup.core.upload.UploadService;
import pumpup.domain.common.Types;
import pumpup.domain.project.Project;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.Agent;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.data.Upload;
import pumpup.domain.data.Upload.Extraction;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.ObjectStore;
import pumpup.infra.config.properties.AgentProps;

import static com.pivovarit.function.ThrowingConsumer.*;

/// The run's working directory, `<workspace-path>/<runId>`: a local copy of its stored input, working, output and
/// agent files plus whatever the tools write. The store and Mongo stay the source of truth; nothing is indexed on disk.
/// Its sibling `<scratch-path>/<runId>` is the sandbox's `/tmp`.
@Slf4j
@Service
@RequiredArgsConstructor
public class RunWorkspaceService {

  /// The files the run was started with, read-only to the model.
  public static final String INPUT_DIR = "input";
  /// The run's working files, read-only to the model: `attachFiles` and file answers put them there.
  public static final String WORKING_DIR = "working";
  /// The run's published files, read-only to the model.
  public static final String OUTPUT_DIR = "output";
  /// Agent context files, read-only to the model.
  public static final String AGENT_DIR = "agent";
  /// Project context files, shared by every agent of the project, read-only to the model.
  public static final String PROJECT_DIR = "project";
  /// The run's copies of the output files of the runs it waited for, `runs/<runId>/<label>`, read-only to the model.
  public static final String RUNS_DIR = "runs";
  /// Extracted-text mirror of the synced dirs (`extracted/{dir}/{label}.txt`), read-only to the model.
  public static final String EXTRACTED_DIR = "extracted";
  /// Each MCP, findRows and aggregateRows call's full result, written by [pumpup.core.agent.tools.ToolResults],
  /// read-only to the model.
  public static final String RESULTS_DIR = "results";
  /// One list for both enforcement layers, the JVM write rule and the sandbox `:ro` mounts: the synced dirs, which
  /// mirror the store, and `results/`, which the JVM writes.
  public static final List<String> READ_ONLY_DIRS = List.of(INPUT_DIR, WORKING_DIR, OUTPUT_DIR, AGENT_DIR,
      PROJECT_DIR, RUNS_DIR, EXTRACTED_DIR, RESULTS_DIR);
  /// The dirs the turn listing puts first, in this order.
  private static final List<String> LISTED_FIRST = List.of(INPUT_DIR, WORKING_DIR, OUTPUT_DIR, AGENT_DIR,
      PROJECT_DIR, RUNS_DIR);
  /// The turn listing's order: the files of [#LISTED_FIRST], then scratch files; by path within a dir.
  private static final Comparator<WorkspaceFile> LIST_ORDER = Comparator
      .comparingInt(RunWorkspaceService::calcListRank)
      .thenComparing(WorkspaceFile::path);

  /// The area of the run that `attachFiles` puts a file in, its dir, and the action that adds to it.
  @RequiredArgsConstructor
  public enum AttachArea {
    WORKING(WORKING_DIR) {
      @Override
      Payload.Action mkAction(List<Attachment> added) {
        var working = new WorkingPatch(Types.MetadataPatch.empty(), added);
        return new Payload.Action("Attached %d file(s)".formatted(added.size()), mkDetail(added), working,
            OutputPatch.empty(), List.of());
      }
    },
    OUTPUT(OUTPUT_DIR) {
      @Override
      Payload.Action mkAction(List<Attachment> added) {
        var output = new OutputPatch(Types.MetadataPatch.empty(), added, List.of(), null);
        return new Payload.Action("Attached %d file(s)".formatted(added.size()), mkDetail(added),
            WorkingPatch.empty(), output, List.of());
      }
    };

    public final String dir;

    /// The action that puts `added` in this area.
    abstract Payload.Action mkAction(List<Attachment> added);

    /// The action's detail: the file names.
    private static Document mkDetail(List<Attachment> added) {
      var names = added.stream().map(Types.Attachment::label).toList();
      return new Document("files", names);
    }
  }

  private final RunRepository runRepository;
  private final UploadRepository uploadRepository;
  private final UploadService uploadService;
  private final EventIngestService eventIngestService;
  private final ObjectStore objectStore;
  private final SandboxHost host;
  private final AgentProps props;
  private final Clock clock;

  /// One file in the workspace, as the turn prompt lists it.
  ///
  /// @param path Relative to the workspace root, `/`-separated.
  /// @param size Bytes.
  public record WorkspaceFile(String path, long size) {

    /// The first segment of the path: the top-level dir, or the file's own name for a file at the root.
    String topDir() {
      return path.split("/", 2)[0];
    }
  }

  /// A prepared workspace: its absolute root, the run's `/tmp` dir, and a per-turn walk of its files (never stored).
  ///
  /// @param files Every file outside `results/` and `extracted/`, in the turn listing's order.
  /// @param resultFiles The count of files in `results/`.
  /// @param extractedCopies The count of files in `extracted/`.
  public record Workspace(Path root, Path scratch, List<WorkspaceFile> files, int resultFiles,
      int extractedCopies) {
  }

  /// Create the run's directory layout and its scratch dir, cap both, sync `input/`, `working/`, `output/`,
  /// `agent/`, `project/` and `runs/` plus their `extracted/` mirrors from the store, and walk the result.
  @SneakyThrows
  public Workspace prepare(Project project, Agent agent, Run run) {
    var root = mkRoot(run);
    var scratch = mkScratch(run);
    // the host first: in Cloud envs it caps the two dirs, and a cap covers only what is created after it
    host.prepareRun(run.id(), root, scratch);
    // before the sandbox runs: its `:ro` binds need the dirs to exist
    Files.createDirectories(root.resolve(RESULTS_DIR));
    Files.createDirectories(root.resolve(RUNS_DIR));
    var inputUploads = mkUploads(run.input().files());
    var workingUploads = mkUploads(run.working().files());
    var outputUploads = mkUploads(run.output().files());
    var agentUploads = mkUploads(agent.files());
    var projectUploads = mkUploads(project.files());
    var runsUploads = run.childOutputs().stream()
        .collect(Collectors.toMap(c -> getChildDir(c.runId()), c -> mkUploads(c.output().files())));
    // the cap is a total per run, synced files included: refuse readably rather than EDQUOT mid-sync
    var synced = Stream.concat(Stream.of(inputUploads, workingUploads, outputUploads, agentUploads, projectUploads),
        runsUploads.values().stream());
    var syncedBytes = synced.flatMap(uploads -> uploads.values().stream()).mapToLong(Upload::size).sum();
    var quota = props.sandbox().workspaceQuota();
    if (syncedBytes > quota.toBytes())
      throw new IllegalStateException("Run files total %d MB, over the %d MB workspace cap: detach files and resume"
          .formatted(syncedBytes >> 20, quota.toMegabytes()));
    runSyncDir(root, INPUT_DIR, inputUploads);
    runSyncDir(root, WORKING_DIR, workingUploads);
    runSyncDir(root, OUTPUT_DIR, outputUploads);
    runSyncDir(root, AGENT_DIR, agentUploads);
    runSyncDir(root, PROJECT_DIR, projectUploads);
    runsUploads.forEach((dir, uploads) -> runSyncDir(root, dir, uploads));

    // A separate walk, not the sync's own bookkeeping: scratch files exist only on disk, so the
    // listing has to come from the tree.
    // never through a symlink: the sandbox can plant one at any path the JVM can read
    try (var walk = Files.walk(root)) {
      var all = walk.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
          .map(p -> new WorkspaceFile(root.relativize(p).toString(), p.toFile().length()))
          .toList();
      // results/ and extracted/ are counted, not listed: they would crowd the turn listing
      var counted = Set.of(RESULTS_DIR, EXTRACTED_DIR);
      var listed = all.stream().filter(f -> !counted.contains(f.topDir())).sorted(LIST_ORDER).toList();
      var resultFiles = countUnder(all, RESULTS_DIR);
      var extractedCopies = countUnder(all, EXTRACTED_DIR);
      return new Workspace(root, scratch, listed, resultFiles, extractedCopies);
    }
  }

  /// The count of `files` in the top-level dir `dir`.
  private static int countUnder(List<WorkspaceFile> files, String dir) {
    return (int) files.stream().filter(f -> f.topDir().equals(dir)).count();
  }

  /// The file's place in the turn listing by its top dir; a scratch file is last.
  private static int calcListRank(WorkspaceFile file) {
    var rank = LISTED_FIRST.indexOf(file.topDir());
    return rank < 0 ? LISTED_FIRST.size() : rank;
  }

  /// The run's input, working and output files keyed by their workspace path.
  public static Map<String, Attachment> mkRunFilesByPath(Run run) {
    var files = new HashMap<String, Attachment>();
    files.putAll(mkFilesByPath(INPUT_DIR, run.input().files()));
    files.putAll(mkFilesByPath(WORKING_DIR, run.working().files()));
    files.putAll(mkFilesByPath(OUTPUT_DIR, run.output().files()));
    return files;
  }

  /// The workspace dir of the files of the run `runId` that a run waited for: `runs/<runId>`.
  public static String getChildDir(ObjectId runId) {
    return "%s/%s".formatted(RUNS_DIR, runId);
  }

  /// `files` keyed by their workspace path: the dir, a slash, the label.
  public static Map<String, Attachment> mkFilesByPath(String dir, List<Attachment> files) {
    return files.stream().collect(Collectors.toMap(a -> "%s/%s".formatted(dir, a.label()), a -> a));
  }

  /// `path` as a path relative to the run's workspace root. The agent's tools take both forms: `Glob` gives
  /// absolute paths.
  ///
  /// @param path Relative to the workspace root, or absolute.
  public String mkWorkspacePath(Run run, String path) {
    var root = mkRoot(run).toAbsolutePath().normalize();
    var file = root.resolve(path).normalize();
    return root.relativize(file).toString();
  }

  /// Put workspace files in the run's `area`, labelled by file name, in one AGENT action (so the activity
  /// notification fires). All or nothing: a name twice in the call, or one already on the run without `replace`, is
  /// refused. A `working/` or `output/` file keeps its upload: it moves to `area`.
  ///
  /// @param paths Relative to the workspace root, or absolute under it.
  /// @param replace Whether a working or output file of the same name is replaced rather than refused.
  @SneakyThrows
  public List<Attachment> attach(Agent agent, Run run, List<String> paths, AttachArea area, boolean replace) {
    var root = mkRoot(run).toRealPath();
    // check every path and name before any upload, so a refused call stores nothing
    var files = paths.stream().map(p -> resolveWorkspaceFile(root, p)).toList();
    var names = files.stream().map(f -> f.getFileName().toString()).toList();
    // a working/ or output/ file moves with its upload; an input file does not, its upload stays claimed as input
    var movable = mkMovableFiles(run);
    var given = files.stream().map(f -> root.relativize(f).toString()).toList();
    checkNames(names, given, movable, replace);
    // upload each, then ingest once: a throw before the ingest attaches nothing (the uploads it strands are swept)
    var attachments = files.stream().map(file -> {
      var onRun = movable.get(root.relativize(file).toString());
      return onRun != null ? onRun : new Attachment(storeRunFile(run, file).id(), file.getFileName().toString());
    }).toList();
    return addFiles(agent, run, attachments, area);
  }

  /// Put `files`, already stored or already on the run, in the run's `area` in one AGENT action; returns them.
  public List<Attachment> addFiles(Agent agent, Run run, List<Attachment> files, AttachArea area) {
    eventIngestService.ingest(agent, run.id(), Types.Actor.AGENT, area.mkAction(files), null);
    // now, not next turn: a Read or Bash later in this turn finds each file where readAttachment does
    var fresh = runRepository.refresh(run);
    syncRunFiles(fresh);
    var names = files.stream().map(Types.Attachment::label).toList();
    log.info("workspace attached {} to {} of run {}", names, area, run.id());
    return files;
  }

  /// Put `files`, already on the run, on the project's Results page as an AGENT event; refused on a run another agent
  /// started, whose result goes back to the run above it as output.
  public void publishResults(Agent agent, Run run, List<Attachment> files) {
    if (run.origin() instanceof Run.Origin.AgentOrigin)
      throw new IllegalStateException("""
          the files are attached, but not published: a run started by another agent cannot publish; return your \
          result as output""");
    eventIngestService.ingest(agent, run.id(), Types.Actor.AGENT, new Payload.ResultsPublished(files), null);
  }

  /// The run's working and output files by workspace path: the files an attach can move.
  private static Map<String, Attachment> mkMovableFiles(Run run) {
    var movable = new HashMap<String, Attachment>();
    movable.putAll(mkFilesByPath(WORKING_DIR, run.working().files()));
    movable.putAll(mkFilesByPath(OUTPUT_DIR, run.output().files()));
    return movable;
  }

  /// Refuse `names` for new files in working or output: a name given twice, or one that a working or output file
  /// has unless `replace`.
  public static void checkNewNames(Run run, List<String> names, boolean replace) {
    var onRun = mkMovableFiles(run);
    checkNames(names, List.of(), onRun, replace);
  }

  /// Store workspace files as new uploads, labelled by file name, for the input of one run that `caller` starts. A
  /// bad path, or a name given twice, is refused before any upload; a name with no known content type fails at its
  /// upload.
  ///
  /// @param paths Relative to the workspace root, or absolute under it.
  @SneakyThrows
  public List<Attachment> storeInputFiles(Run caller, List<String> paths) {
    var root = mkRoot(caller).toRealPath();
    var files = paths.stream().map(p -> resolveWorkspaceFile(root, p)).toList();
    var names = files.stream().map(f -> f.getFileName().toString()).toList();
    checkDistinctNames(names);
    // always a new upload: an upload has one owner, so two runs never share one
    return files.stream().map(file -> {
      var upload = storeRunFile(caller, file);
      return new Attachment(upload.id(), file.getFileName().toString());
    }).toList();
  }

  /// Sync `working/` and `output/` and their `extracted/` mirrors from `run`, which the caller just loaded. Both
  /// dirs, because a file that moved left the other one.
  @SneakyThrows
  public void syncRunFiles(Run run) {
    var root = mkRoot(run).toRealPath();
    runSyncDir(root, WORKING_DIR, mkUploads(run.working().files()));
    runSyncDir(root, OUTPUT_DIR, mkUploads(run.output().files()));
  }

  /// `path` as a regular file in the run's workspace, symlinks resolved; anything else is refused.
  ///
  /// @param path Relative to the workspace root, or absolute under it.
  @SneakyThrows
  public Path resolveFile(Run run, String path) {
    var root = mkRoot(run).toRealPath();
    return resolveWorkspaceFile(root, path);
  }

  /// `path` as a regular file inside `root`, symlinks resolved: the sandbox can plant one pointing at any host path.
  /// A missing file throws `NoSuchFileException`.
  @SneakyThrows
  public static Path resolveWorkspaceFile(Path root, String path) {
    var realRoot = root.toRealPath();
    var real = realRoot.resolve(path).toRealPath();
    if (!real.startsWith(realRoot) || !Files.isRegularFile(real))
      throw new IllegalArgumentException("%s is not a file in your workspace".formatted(path));
    return real;
  }

  /// Refuse a name given twice, since the label is the file name, and one that another working or output file has
  /// unless `replace`.
  ///
  /// @param given The workspace paths of the call.
  /// @param onRun The run's working and output files by workspace path.
  private static void checkNames(List<String> names, List<String> given, Map<String, Attachment> onRun,
      boolean replace) {
    checkDistinctNames(names);
    // a run file that is itself given moves, so its own name is free
    var clashes = onRun.entrySet().stream().filter(e -> !given.contains(e.getKey()))
        .map(e -> e.getValue().label()).filter(names::contains).toList();
    if (!replace && !clashes.isEmpty())
      throw new IllegalArgumentException("%s already attached; rename, or pass replace: true"
          .formatted(String.join(", ", clashes)));
  }

  /// Refuse a name given twice: the label is the file name, and a label names one file.
  private static void checkDistinctNames(List<String> names) {
    var repeated = names.stream().filter(n -> Collections.frequency(names, n) > 1).distinct().toList();
    if (!repeated.isEmpty())
      throw new IllegalArgumentException("%s named more than once; copy them to distinct names first"
          .formatted(String.join(", ", repeated)));
  }

  /// Sync the dir `dir` and its `extracted/` mirror from `uploads`, keyed by label.
  private void runSyncDir(Path root, String dir, Map<String, Upload> uploads) {
    runSync(root.resolve(dir), mkSourceEntries(uploads));
    runSync(root.resolve(EXTRACTED_DIR).resolve(dir), mkExtractedEntries(uploads));
  }

  /// Store one workspace file as an upload owned by the agent; refuses a name with no known content type.
  @SneakyThrows
  public Upload storeRunFile(Run run, Path file) {
    var name = file.getFileName().toString();
    var type = ContentTypes.getContentType(name)
        .orElseThrow(() -> new IllegalArgumentException("%s has no known content type".formatted(name)));
    return uploadService.store("agent", new FileSystemResource(file), type, Files.size(file));
  }

  /// Store `content` as an upload owned by the agent, of type `contentType`.
  public Upload storeRunBytes(Run run, byte[] content, String contentType) {
    var resource = new ByteArrayResource(content);
    return uploadService.store("agent", resource, contentType, content.length);
  }

  /// Delete both of the run's dirs. For a run that closed DONE: never resumable, so nothing re-materialises them.
  public void remove(Run run) {
    // the loop reaches this only when its own turn closed the run; a human closing a loop-less run leaves the
    // dirs to the sweep, which is why the sweep stays
    host.removeRun(mkRoot(run), mkScratch(run));
    log.info("workspace removed {}", run.id());
  }

  /// Delete the workspace and scratch dirs of every run that no longer exists or has been finished for
  /// `workspaceTtl` — a swept run that resumes just re-materialises. Principal-less: the run lookup is cross-tenant.
  @SneakyThrows
  public void sweep() {
    var workspaces = Path.of(props.sandbox().workspacePath());
    if (!Files.isDirectory(workspaces))
      return;
    var scratches = Path.of(props.sandbox().scratchPath());
    var cutoff = clock.instant().minus(props.workspaceTtl());
    try (var dirs = Files.list(workspaces)) {
      for (var root : dirs.toList()) {
        var id = root.getFileName().toString();
        var run = runRepository.findById(new ObjectId(id));
        var stale = run.map(r -> r.finished() && !r.audit().lastModifiedAt().isAfter(cutoff)).orElse(true);
        // per run: one failure must not leave every later dir unswept
        if (stale) {
          try {
            host.removeRun(root, scratches.resolve(id));
            log.info("workspace swept {}", id);
          } catch (Exception e) {
            log.error("workspace sweep failed for {}", id, e);
          }
        }
      }
    }
  }

  /// `<workspace-path>/<runId>` — `.local/data/workspaces` locally.
  private Path mkRoot(Run run) {
    return Path.of(props.sandbox().workspacePath()).resolve(run.id().toString());
  }

  /// `<scratch-path>/<runId>` — the sandbox's `/tmp`; the local SSD in Cloud, `.local/cache/sandbox-tmp` locally.
  private Path mkScratch(Run run) {
    return Path.of(props.sandbox().scratchPath()).resolve(run.id().toString());
  }

  /// One file a sync must materialise: its name in the dir, the stored object behind it, that object's crc32c.
  private record SyncEntry(String name, String objectKey, String checksum) {
  }

  /// Resolve `attachments` to their uploads by label — one tenant-scoped batch query (the id map is the join
  /// index); an entry whose upload is gone is a broken invariant, not a case.
  private Map<String, Upload> mkUploads(List<Attachment> attachments) {
    var ids = attachments.stream().map(Types.Attachment::uploadId).toList();
    var byId = uploadRepository.findByIdIn(ids).stream().collect(Collectors.toMap(Upload::id, u -> u));
    return attachments.stream().collect(Collectors.toMap(
        Types.Attachment::label,
        a -> Objects.requireNonNull(byId.get(a.uploadId()), "upload missing: " + a.uploadId())));
  }

  /// The raw files: one per label, backed by the upload's blob.
  private static List<SyncEntry> mkSourceEntries(Map<String, Upload> byLabel) {
    return byLabel.entrySet().stream()
        .map(e -> new SyncEntry(e.getKey(), e.getValue().objectKey(), e.getValue().checksum()))
        .toList();
  }

  /// The mirror files: `<label>.txt` over the extraction sibling, for uploads that have one — a skipped or
  /// failed extraction contributes nothing, so its would-be mirror file is deleted as unlisted.
  private static List<SyncEntry> mkExtractedEntries(Map<String, Upload> byLabel) {
    return byLabel.entrySet().stream()
        .map(e -> e.getValue().extraction() instanceof Extraction(var path, var checksum)
            ? new SyncEntry(e.getKey() + ".txt", path, checksum)
            : null)
        .filter(Objects::nonNull)
        .toList();
  }

  /// Make `dir` hold exactly `entries` (one file per name): fetch what is missing or whose crc32c differs
  /// from the store snapshot, delete what is no longer listed.
  @SneakyThrows
  private void runSync(Path dir, List<SyncEntry> entries) {
    Files.createDirectories(dir);
    var wanted = new HashSet<String>();
    for (var entry : entries) {
      var target = dir.resolve(entry.name());
      wanted.add(target.getFileName().toString());
      // the checksum is the store's read-back crc32c, so a matching local file is byte-identical: skip the fetch.
      // A same-label replacement (new upload id) fails the compare and is overwritten in place.
      if (!Files.exists(target) || !mkCrc32c(target).equals(entry.checksum())) {
        var bytes = objectStore.read(entry.objectKey());
        Files.write(target, bytes);
        log.debug("workspace materialised {} ({} bytes)", target, bytes.length);
      }
    }
    // anything not on the list any more (a detached agent file) leaves the dir with it
    try (var listing = Files.list(dir)) {
      listing
          .filter(p -> !wanted.contains(p.getFileName().toString()))
          .forEach(unchecked(Files::delete));
    }
  }

  /// The file's crc32c in the store's form (base64 of the big-endian checksum).
  @SneakyThrows
  private static String mkCrc32c(Path file) {
    var crc = new CRC32C();
    crc.update(Files.readAllBytes(file));
    var bigEndian = ByteBuffer.allocate(4).putInt((int) crc.getValue()).array();
    return Base64.getEncoder().encodeToString(bigEndian);
  }
}
