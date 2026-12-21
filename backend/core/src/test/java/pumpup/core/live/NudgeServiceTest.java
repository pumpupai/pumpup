package pumpup.core.live;

import java.util.List;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.live.Nudge.Agent;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;

import static org.assertj.core.api.Assertions.*;

/// [NudgeService] fan-out: every publish site lands the right arm on the event's tenant only, including the
/// non-transactional append that rides `fallbackExecution`.
class NudgeServiceTest extends BaseIntegrationTest {

  @Autowired
  NudgeService nudgeService;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventIngestService eventIngestService;

  private pumpup.domain.project.Agent demo;

  @BeforeEach
  void setUp() {
    authAsAgent();
    demo = agentRepository
        .insert(pumpup.domain.project.Agent.create(new ObjectId(), "Demo"));
  }

  /// The stream gets a `Run` for the note (fallback path), an `Agent` for the rename, and a `Run` for the delete.
  @Test
  void fansOutToOpenStreams() {
    var sub = nudgeService.register();
    try {
      var run = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin());
      sub.queue().clear();
      // a note is the non-transactional append → the listener's fallbackExecution path
      eventIngestService.ingest(demo, run.id(), Types.Actor.HUMAN, new Payload.Note("hi", false), null);
      assertThat(sub.queue()).contains(new Nudge.Run(demo.id(), run.id()));

      agentService.updateAgent(demo.id(), "Demo 2", null, List.of(), List.of());
      assertThat(sub.queue()).contains(new Agent(demo.id()));

      sub.queue().clear();
      runService.deleteRun(run.id());
      assertThat(sub.queue()).as("a delete leaves no event, so it nudges on its own")
          .contains(new Nudge.Run(demo.id(), run.id()));
    } finally {
      nudgeService.unregister(sub);
    }
    assertThat(nudgeService.countSubscribers()).isZero();
  }
}
