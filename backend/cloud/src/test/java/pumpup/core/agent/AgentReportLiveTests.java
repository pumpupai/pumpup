package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

import pumpup.core.upload.ContentTypes;
import pumpup.domain.project.Agent;
import pumpup.domain.project.Project;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.GcsObjectStore;
import pumpup.io.tasks.DevSeeder;

import static org.junit.jupiter.api.Assertions.*;

/// Live report smoke, gated on `PUMPUP_AI_LIVE_TEST` (see [AgentLiveTestBase]): the agent builds a report with
/// `pumpup.report` in the sandbox and saves it with `report.save`, so the report and its Parquet files become output.
@EnabledIfEnvironmentVariable(named = "PUMPUP_AI_LIVE_TEST", matches = ".+")
class AgentReportLiveTests extends AgentLiveTestBase {

  private static final String INSTRUCTIONS = """
      Produce a spend report from one quarter's raw transactions.

      1. Write the run input's transactionsCsv to transactions.csv in your workspace.
      2. Draw a small PNG badge with Pillow that shows the quarter's total spend, saved as badge.png.
      3. Build a report named "spend": a group of two metrics (total spend, number of transactions); tabs with \
      two charts (spend per category, spend per month); a data table of the transactions folded under a toggle; and \
      the badge image. Save it with report.save (area OUTPUT).
      4. Move the run to Complete.
      """;

  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  GcsObjectStore objectStore;
  @Autowired
  ObjectMapper objectMapper;

  /// The run completes with one report of the report type, holding a group, tabs, a toggle and an image, and its
  /// Parquet files and PNG beside it in the output.
  @Test
  void theAgentBuildsAndSavesAReport() {
    assertTimeoutPreemptively(Duration.ofMinutes(5), () -> {
      var tenant = authAsAgent();
      var project = projectRepository
          .insert(Project.create("Live", Project.DEFAULT_ICON, new ObjectId()));
      var agent = agentRepository.insert(
          Agent.create(project.id(), "Live report").withInstructions(INSTRUCTIONS));
      var input = new RunData(DevSeeder.DATA_CRUNCH_INPUT, List.of(), "");
      var run = runService.createRun(agent, "Q3 spend report", input, new Origin.ManualOrigin());

      var done = runUntil(agent, run.id(), Run.Status.DONE);

      assertNull(done.stopReason(), "closed on the Complete step, not a failure");
      var uploads = done.output().files().stream().map(a -> uploadRepository.findByIdThrow(a.uploadId())).toList();
      var types = uploads.stream().map(Upload::contentType).toList();
      assertEquals(1, Collections.frequency(types, ContentTypes.REPORT), types.toString());
      assertTrue(types.contains(ContentTypes.PARQUET), types.toString());
      assertTrue(types.contains("image/png"), types.toString());
      var report = uploads.get(types.indexOf(ContentTypes.REPORT));
      var blockTypes = objectMapper.readTree(objectStore.read(report.objectKey())).findValuesAsString("type");
      assertTrue(blockTypes.containsAll(List.of("group", "metric", "select", "chart", "toggle", "datatable", "media")),
          blockTypes.toString());
      for (var upload : uploads)
        objectStore.delete(upload.objectKey());
    });
  }
}
