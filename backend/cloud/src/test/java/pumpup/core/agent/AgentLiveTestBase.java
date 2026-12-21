package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import pumpup.BaseIntegrationTest;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;

import static org.junit.jupiter.api.Assertions.*;

/// Live smokes on real Gemini (set PUMPUP_AI_LIVE_TEST=1 — the gate sits on each subclass: JUnit does not inherit
/// `@EnabledIfEnvironmentVariable`). The run loop stays off under test; `runUntil` drives agent turns directly,
/// standing in for it.
// Gemini reads attachments straight from the bucket by gs:// URI
@TestPropertySource(properties = "app.test.real-gcs=true")
abstract class AgentLiveTestBase extends BaseIntegrationTest {

  @Autowired
  RunAgentService runAgentService;
  @Autowired
  RunService runService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;

  /// Drive agent turns (max 4) until the run reaches `target`; fails if it never does.
  Run runUntil(Agent agent, ObjectId runId, Run.Status target) {
    for (int i = 0; i < 4; i++) {
      var run = runRepository.findByIdThrow(runId);
      if (run.status() == target)
        return run;
      assertEquals(Run.Status.RUNNING, run.status(), "run must be drivable on the way to " + target);
      runAgentService.turn(agent, run, null);
    }
    var run = runRepository.findByIdThrow(runId);
    assertEquals(target, run.status(), "run did not reach %s within 4 turns".formatted(target));
    return run;
  }
}
