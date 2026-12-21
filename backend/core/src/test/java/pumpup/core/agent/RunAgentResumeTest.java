package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunAgentServiceTest.ScriptedChatModel;
import pumpup.core.hitl.RunLoopService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;

import static org.junit.jupiter.api.Assertions.*;

/// Kill-the-loop-mid-run recovery, the outcome pumpupai/monorepo#113 exists for: the boot rescan's fresh loop
/// continues the same Mongo transcript with only the event delta, driven by the cursor on its turn messages.
/// `@SpringBootTest` integration,
/// against real Mongo and the run loop, with the scripted `ChatModel` from [RunAgentServiceTest] standing in
/// for Gemini.
@TestPropertySource(properties = "app.run-loop.enabled=true")
@Import(RunAgentServiceTest.ScriptedModel.class)
class RunAgentResumeTest extends BaseIntegrationTest {

  @Autowired
  RunLoopService runLoopService;
  @Autowired
  ScriptedChatModel model;
  @Autowired
  SessionService sessionService;
  @Autowired
  RunService runService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;

  private Agent agent;

  /// A fresh tenant and agent, and the scripted model's recorded prompts/replies/failures cleared.
  @BeforeEach
  void setUp() {
    var tenant = authAsAgent();
    var project = projectRepository
        .insert(Project.create("Finance ops", Project.DEFAULT_ICON, new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Vendor onboarding"));
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
  }

  /// After an interrupt + boot rescan, the respawned loop replays the durable transcript and opens a new turn with
  /// only the events the killed turn had not shown — none lost, none shown twice.
  @Test
  void aRespawnedLoopContinuesTheSameTranscript() {
    // turn 1 (two model calls: the tool call, then a text finish) records an action, whose self-wake starts turn 2
    // at once; turn 2's model call hangs until interrupted. A RUNNING agent-owned run only ever dies mid-turn: a
    // parked one would have stalled and halted instead
    model.replies.add(RunAgentServiceTest.mkToolCall("recordAction", "{\"description\":\"looked at the case\"}"));
    model.replies.add(new AssistantMessage("Recorded."));
    model.replies.add(ScriptedChatModel.HOLD);
    model.holding.set(null);
    var run = runService.createRun(agent, "Acme Corp", RunData.empty(), new Origin.ManualOrigin());
    awaitTurn(run.id(), 1);
    awaitHold();

    // the JVM-death stand-in: the loop thread dies mid-turn 2; the Mongo transcript, cursor included, survives
    runLoopService.interrupt(run.id());
    model.replies.clear(); // an interrupt landing before the hold was polled would otherwise hang the respawn
    runLoopService.restartLoops();
    awaitTurn(run.id(), 2);

    try {
      var second = model.prompts.getLast();
      var replayed = second.getInstructions().stream().map(Message::getText).toList();
      assertTrue(replayed.stream().anyMatch(t -> t != null && t.contains("Event history (complete)")),
          "turn 1's user prompt is replayed from the durable session");
      var delta = RunAgentServiceTest.lastUserText(second);
      assertTrue(delta.contains("Events since your last turn"), delta);
      assertFalse(delta.contains("Event history"), "the event prefix is not re-dumped: " + delta);

      // one USER append per turn, the killed one included; the action is shown once, by the killed turn's message
      var users = sessionService.getMessages(run.id().toString()).stream()
          .filter(m -> m.getMessageType() == MessageType.USER).map(Message::getText).toList();
      assertEquals(3, users.size());
      assertEquals(1, users.stream().filter(t -> t.contains("looked at the case")).count());
      assertTrue(users.get(1).contains("looked at the case"), users.get(1));
    } finally {
      runLoopService.interrupt(run.id()); // don't leave a parked loop behind in the shared context
    }
  }

  /// Poll until the run's transcript holds `turns` closing replies: one ends each finished turn.
  private void awaitTurn(ObjectId runId, int turns) {
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (countClosingReplies(runId) < turns)
        Thread.sleep(25);
    });
  }

  /// The model replies of the run's transcript that call no tool.
  private long countClosingReplies(ObjectId runId) {
    return sessionService.getMessages(runId.toString()).stream()
        .filter(m -> m instanceof AssistantMessage a && !a.hasToolCalls()).count();
  }

  /// Poll until a model call hangs on the scripted hold: the turn's opening message is stored by then.
  private void awaitHold() {
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (model.holding.get() == null)
        Thread.sleep(25);
    });
  }
}
