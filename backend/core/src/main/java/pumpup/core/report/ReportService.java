package pumpup.core.report;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.sandbox.RunWorkspaceService.AttachArea;
import pumpup.core.upload.ContentTypes;
import pumpup.domain.project.Agent;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.Run;

/// Saves an agent's report (`reports.md`): a JSON block tree whose `files` map names its Parquet and image files.
/// The report and those files become run files, as uploads.
@Service
@RequiredArgsConstructor
public class ReportService {

  /// The report's shape, exported from the Python structs (`pylib/pumpup/report.py`).
  private static final LazyConstant<Schema> SCHEMA = LazyConstant.of(ReportService::loadSchema);
  /// Schema errors shown in a refusal.
  private static final int MAX_ERRORS = 10;

  private final RunWorkspaceService runWorkspaceService;
  private final ObjectMapper objectMapper;

  /// A report file. `files` maps a name to a path relative to the report, or to an upload id once stored. The
  /// blocks pass through as written.
  record Report(int version, @Nullable String title, Map<String, String> files, JsonNode blocks) {
  }

  /// The report schema from the classpath.
  @SneakyThrows
  private static Schema loadSchema() {
    try (var in = ReportService.class.getClassLoader().getResourceAsStream("report/report.schema.json")) {
      return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in);
    }
  }

  /// Check the report at `path` against the schema, then put it and its files in the run's `area` in one action. In
  /// the stored report, each `files` value is that file's upload id.
  ///
  /// @param path The report file, relative to the workspace root or absolute under it.
  /// @param replace Whether a working or output file of the same name is replaced rather than refused.
  @SneakyThrows
  public List<Attachment> save(Agent agent, Run run, String path, AttachArea area, boolean replace) {
    // check the shape, then parse; the blocks stay a tree, since nothing here reads them
    var reportFile = runWorkspaceService.resolveFile(run, path);
    var tree = objectMapper.readTree(reportFile.toFile());
    var errors = SCHEMA.get().validate(tree);
    if (!errors.isEmpty())
      throw mkRefusal(errors);
    var report = objectMapper.treeToValue(tree, Report.class);

    // every file and name is checked before the first upload; the uploads of a failed save are swept as orphans
    var files = resolveFiles(run, reportFile, report.files());
    var names = Stream.concat(Stream.of(reportFile), files.values().stream())
        .map(f -> f.getFileName().toString())
        .toList();
    RunWorkspaceService.checkNewNames(run, names, replace);

    // upload the files, then the report with their upload ids in its map
    var storedFiles = storeFiles(run, files);
    var stored = new Report(report.version(), report.title(), mkUploadIds(storedFiles), report.blocks());
    var bytes = objectMapper.writeValueAsBytes(stored);
    var upload = runWorkspaceService.storeRunBytes(run, bytes, ContentTypes.REPORT);

    // one action adds them all to the run, the report first
    var attachments = new ArrayList<Attachment>();
    attachments.add(new Attachment(upload.id(), reportFile.getFileName().toString()));
    attachments.addAll(storedFiles.values());
    return runWorkspaceService.addFiles(agent, run, attachments, area);
  }

  /// The refusal of a report: its first [#MAX_ERRORS] schema errors, one per line.
  private static IllegalArgumentException mkRefusal(List<Error> errors) {
    var lines = errors.stream().limit(MAX_ERRORS).map(Error::getMessage).collect(Collectors.joining("\n"));
    return new IllegalArgumentException("Report not saved:\n%s".formatted(lines));
  }

  /// Each of `paths`, relative to the report's dir, as a file in the workspace, under the same name.
  private Map<String, Path> resolveFiles(Run run, Path reportFile, Map<String, String> paths) {
    return paths.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
        e -> runWorkspaceService.resolveFile(run, reportFile.resolveSibling(e.getValue()).toString())));
  }

  /// Each of `files` stored as an upload labelled with its file name, under the same name.
  private Map<String, Attachment> storeFiles(Run run, Map<String, Path> files) {
    return files.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> {
      var upload = runWorkspaceService.storeRunFile(run, e.getValue());
      return new Attachment(upload.id(), e.getValue().getFileName().toString());
    }));
  }

  /// The upload id of each of `files`, under the same name.
  private static Map<String, String> mkUploadIds(Map<String, Attachment> files) {
    return files.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
        e -> e.getValue().uploadId().toString()));
  }
}
