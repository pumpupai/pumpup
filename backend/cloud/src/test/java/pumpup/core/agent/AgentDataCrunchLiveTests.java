package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;

import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Actor;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.EventRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.Agent;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.io.tasks.DevSeeder;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.blob.GcsObjectStore;

import static org.junit.jupiter.api.Assertions.*;

/// Live sandbox smoke, gated on `PUMPUP_AI_LIVE_TEST` (see [AgentLiveTestBase]): the seeded "Data Crunch" agent —
/// the agent writes the CSV into its workspace, crunches it with `Bash` + python in the sandbox, and the summary it
/// attaches with `attachFiles` becomes a run attachment alongside its recorded action.
@EnabledIfEnvironmentVariable(named = "PUMPUP_AI_LIVE_TEST", matches = ".+")
class AgentDataCrunchLiveTests extends AgentLiveTestBase {

  @Autowired
  EventRepository eventRepository;
  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  GcsObjectStore objectStore;

  /// The run completes with `spend-by-category.csv` attached and an AGENT action on the record.
  @Test
  void bashCrunchesTheCsvAndTheSummaryBecomesAnAttachment() {
    assertTimeoutPreemptively(Duration.ofMinutes(5), () -> {
      var tenant = authAsAgent();
      var project = projectRepository
          .insert(Project.create("Live", Project.DEFAULT_ICON, new ObjectId()));
      var agent = agentRepository.insert(
          Agent.create(project.id(), "Live data crunch")
              .withInstructions(DevSeeder.DATA_CRUNCH_INSTRUCTIONS));
      var input = new RunData(DevSeeder.DATA_CRUNCH_INPUT, List.of(), "");
      var run = runService.createRun(agent, "Q3 spend summary", input, new Origin.ManualOrigin());

      var done = runUntil(agent, run.id(), Run.Status.DONE);

      assertNull(done.stopReason(), "closed on the Complete step, not a failure");
      var labels = done.output().files().stream().map(Types.Attachment::label).toList();
      assertTrue(labels.contains("spend-by-category.csv"), labels.toString());
      var events = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited());
      assertTrue(events.stream().anyMatch(e -> e.eventType() == EventType.ACTION && e.source() == Actor.AGENT),
          "an AGENT action records the totals");
      for (var attachment : done.output().files())
        objectStore.delete(uploadRepository.findByIdThrow(attachment.uploadId()).objectKey());
    });
  }
}
