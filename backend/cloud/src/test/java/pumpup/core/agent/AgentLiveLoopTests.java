package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;

import pumpup.core.hitl.HumanInputService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.project.Project;
import pumpup.domain.project.Agent;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.io.tasks.DevSeeder;

import static org.junit.jupiter.api.Assertions.*;

/// Live gate-and-resume smoke, gated on `PUMPUP_AI_LIVE_TEST` (see [AgentLiveTestBase]): the agent drives a run to
/// an approval gate (returnDirect turn end), the decision lands in-process, and the resumed session — replaying
/// the appended gate TOOL message — completes the run.
@EnabledIfEnvironmentVariable(named = "PUMPUP_AI_LIVE_TEST", matches = ".+")
class AgentLiveLoopTests extends AgentLiveTestBase {

  @Autowired
  HumanInputService humanInputService;
  @Autowired
  EventRepository eventRepository;

  /// A gate-then-approve-then-resume run completes end to end against real Gemini.
  @Test
  void gateThenApprovalThenResumeCompletesTheRun() {
    assertTimeoutPreemptively(Duration.ofMinutes(3), () -> {
      var tenant = authAsAgent();
      var project = projectRepository
          .insert(Project.create("Live", Project.DEFAULT_ICON, new ObjectId()));
      var agent = agentRepository.insert(
          Agent.create(project.id(), "Live expense approval")
              .withInstructions(DevSeeder.EXPENSE_APPROVAL_INSTRUCTIONS));
      var input = new RunData(DevSeeder.EXPENSE_APPROVAL_INPUT, List.of(), "");
      var run = runService.createRun(agent, "Live smoke", input, new Origin.ManualOrigin());

      var waiting = runUntil(agent, run.id(), Run.Status.WAITING);
      assertNotNull(waiting.waitingSince());
      var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
          .filter(e -> e.eventType() == EventType.APPROVAL_REQUESTED).findFirst().orElseThrow();

      humanInputService.recordApprovalResponse(request.id(), new Outcome(OutcomeType.APPROVE, null, null), null,
          new ObjectId());

      var done = runUntil(agent, run.id(), Run.Status.DONE);
      assertNull(done.stopReason(), "closed on the Complete step, not a failure");
    });
  }
}
