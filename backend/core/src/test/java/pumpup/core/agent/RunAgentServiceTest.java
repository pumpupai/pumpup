package pumpup.core.agent;

import module java.base;
import gg.jte.generated.precompiled.Templates;
import lombok.SneakyThrows;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.google.genai.metadata.GoogleGenAiUsage;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Limit;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.json.JsonMapper;

import pumpup.BaseIntegrationTest;
import pumpup.core.billing.BillingOperations.TurnUsage;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.tools.AgentPrompts;
import pumpup.core.hitl.HumanInputService;
import pumpup.infra.ai.FailedFinishAdvisor.FailedFinishException;
import pumpup.core.hitl.RunAgent.Retry;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.hitl.EventIngestService.ChildStart;
import pumpup.core.upload.UploadService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.data.TableService;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.domain.run.RunTypes.Outcome;
import pumpup.domain.run.RunTypes.OutcomeType;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.data.FormService;
import pumpup.domain.integration.Secret;
import pumpup.domain.integration.SecretRepository;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.infra.ai.PUGoogleGenAiChatModel;
import pumpup.infra.blob.ObjectStore;
import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/// Agent turns end-to-end with a scripted model: prompts carry the agent + run delta, tools round-trip
/// against real Mongo under the loop's principal in a session-backed transcript, the write tools mutate the run
/// through ingest — transitions, patches, ticks, exceptions, 409s back as tool text — and the filesystem tools
/// work the run's workspace, confined to it.
@Import(RunAgentServiceTest.ScriptedModel.class)
public class RunAgentServiceTest extends BaseIntegrationTest {

  /// Shadows the Google model as the single `ChatModel` the auto-configured `ChatClient.Builder` wraps.
  @TestConfiguration
  public static class ScriptedModel {
    @Bean
    @Primary
    ScriptedChatModel scriptedChatModel() {
      return new ScriptedChatModel();
    }
  }

  /// Records every prompt; throws while `failures` holds a budget, else answers from the queued script (a [#HOLD]
  /// reply blocks until interrupted), then "done" once dry. Thread-safe — the resume test reads it across the loop
  /// thread.
  public static final class ScriptedChatModel implements ChatModel {
    /// Queued in `replies`, this call never answers: a model round-trip in flight when the JVM dies.
    public static final AssistantMessage HOLD = new AssistantMessage("hold");
    /// Queued in `replies`, this call ends on a tool call Gemini could not parse: no text, no tool calls.
    /// Gemini's explanation of the malformed call rides on the reply, as [PUGoogleGenAiChatModel] puts it there.
    public static final AssistantMessage MALFORMED = AssistantMessage.builder().content("")
        .properties(Map.of(PUGoogleGenAiChatModel.FINISH_MESSAGE, "Malformed function call: print(")).build();
    /// Queued in `replies`, this call ends at the output-token cap, partway through its text.
    public static final AssistantMessage CUT = new AssistantMessage("partway thr");
    /// Queued in `replies`, this call ends at the cap after three complete tool calls, two of one tool.
    public static final AssistantMessage CUT_CALLS = AssistantMessage.builder().content("").toolCalls(List.of(
        new ToolCall("1", "function", "Write", "{}"), new ToolCall("2", "function", "Bash", "{}"),
        new ToolCall("3", "function", "Write", "{}"))).build();
    public final List<Prompt> prompts = new CopyOnWriteArrayList<>();
    public final Deque<AssistantMessage> replies = new ConcurrentLinkedDeque<>();
    public final AtomicInteger failures = new AtomicInteger();
    /// The thread of the last [#HOLD] call, for a test to interrupt.
    public final AtomicReference<Thread> holding = new AtomicReference<>();

    /// The client seeds request options from the model's — they must be tool-calling ones or tools are dropped.
    @Override
    public ChatOptions getOptions() {
      return ToolCallingChatOptions.builder().build();
    }

    /// Consumes one failure-budget throw if any remains, else pops the next queued reply (or "done" if empty).
    @Override
    @SneakyThrows
    public ChatResponse call(Prompt prompt) {
      prompts.add(prompt);
      if (failures.getAndUpdate(n -> Math.max(0, n - 1)) > 0)
        throw new IllegalStateException("scripted model failure");
      var reply = Objects.requireNonNullElseGet(replies.poll(), () -> new AssistantMessage("done"));
      if (reply == HOLD) {
        holding.set(Thread.currentThread());
        new Semaphore(0).acquire(); // only an interrupt ends it
      }
      // Gemini's shape: 10 prompt tokens, 4 of them cached; 5 completion tokens plus 2 of thinking
      var usage = new GoogleGenAiUsage(10, 5, 17, 2, 4, null, null, null, null, null, null, null);
      var metadata = ChatResponseMetadata.builder().model("scripted").usage(usage).build();
      if (reply == MALFORMED || reply == CUT || reply == CUT_CALLS) {
        var reason = reply == MALFORMED ? "MALFORMED_FUNCTION_CALL" : "MAX_TOKENS";
        var finish = ChatGenerationMetadata.builder().finishReason(reason).build();
        return new ChatResponse(List.of(new Generation(reply, finish)), metadata);
      }
      return new ChatResponse(List.of(new Generation(reply)), metadata);
    }
  }

  @Autowired
  RunAgentService runAgentService;
  @Autowired
  Clock clock;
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
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  HumanInputService humanInputService;
  @Autowired
  RunWorkspaceService workspaceService;
  @Autowired
  UploadRepository uploadRepository;
  @Autowired
  ObjectStore objectStore;
  @Autowired
  EventIngestService ingest;
  @Autowired
  UploadService uploadService;
  @Autowired
  Templates templates;
  @Autowired
  AgentProps props;
  @Autowired
  SecretRepository secretRepository;
  @Autowired
  FormService formService;
  @Autowired
  TableService tableService;

  private Tenant tenant;
  private Project project;
  private Agent agent;
  private Run run;
  /// Default-graph step ids, minted per agent — captured, not hardcoded.
  private String ready;
  private String inProgress;
  private String complete;

  /// A fresh tenant, project, agent (default step graph) and run, and the scripted model's queues cleared.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    project = projectRepository
        .insert(Project.create("Finance ops", Project.DEFAULT_ICON, new ObjectId()));
    agent = agentRepository.insert(Agent.create(project.id(), "Vendor onboarding"));
    ready = agent.steps().initialStepId();
    inProgress = agent.steps().findStepByLabel("In Progress").orElseThrow().id();
    complete = agent.steps().findStepByLabel("Complete").orElseThrow().id();
    run = runService.createRun(agent, "Acme Corp", RunData.empty(), new Origin.ManualOrigin());
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
  }

  /// Store `bytes` as an upload and attach it to the run under `label` via an agent action; returns the run
  /// as the loop would next pass it.
  private Upload attach(String label, byte[] bytes, String contentType) {
    var upload = uploadService.store("test-user", new ByteArrayResource(bytes), contentType,
        bytes.length);
    var payload = new Payload.Action("attached", new Document(), WorkingPatch.empty(),
        new OutputPatch(Types.MetadataPatch.empty(), List.of(new Attachment(upload.id(), label)), List.of(), null),
        List.of());
    ingest.ingest(agent, run.id(), Types.Actor.AGENT, payload, null);
    run = runRepository.findByIdThrow(run.id());
    return upload;
  }

  /// Replace the run under test with one started from `text`, `data` and one input file `brief.pdf`.
  private Upload createRunWithInput(String text, Document data) {
    var bytes = "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8);
    var upload = uploadService.store("test-user", new ByteArrayResource(bytes), "application/pdf",
        bytes.length);
    var input = new RunData(data, List.of(new Attachment(upload.id(), "brief.pdf")), text);
    run = runService.createRun(agent, "With input", input, new Origin.ManualOrigin());
    return upload;
  }

  /// A real 1x1 PNG, so image metadata extraction parses it and the upload's byte check passes.
  @SneakyThrows
  public static byte[] mkPng() {
    var out = new ByteArrayOutputStream();
    ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
    return out.toByteArray();
  }

  /// A one-paragraph docx carrying `text`: binary, so the upload gets an extracted text copy.
  @SneakyThrows
  private static byte[] mkDocx(String text) {
    try (var doc = new XWPFDocument()) {
      doc.createParagraph().createRun().setText(text);
      var out = new ByteArrayOutputStream();
      doc.write(out);
      return out.toByteArray();
    }
  }

  /// A read-only turn's prompts carry the agent, run snapshot, LA time and event history and offer the full
  /// toolset; the tool round-trips real events, and a second turn replays history, sending only the delta.
  @Test
  void turnReadsEventsThroughTheToolAndKeepsTheTranscript() {
    model.replies.add(mkToolCall("listRunEvents", "{\"limit\":20}"));
    model.replies.add(new AssistantMessage("Observed: fresh run, nothing actionable yet."));

    var result = runAgentService.turn(agent, run, null);

    assertEquals("Observed: fresh run, nothing actionable yet.", result.status());
    assertFalse(result.limitHit(), "an ordinary turn hits no limit");
    // round 1: agent in the system prompt, run snapshot + first-turn history in the user prompt, tools offered
    assertEquals(2, model.prompts.size());
    var first = model.prompts.get(0);
    var system = systemText(first);
    assertTrue(system.contains("Vendor onboarding"));
    assertFalse(system.contains("## Your metadata"), "an empty bag leaves the block out: " + system);
    var user = lastUserText(first);
    // the test clock is 2024-01-15T10:00Z
    assertTrue(user.contains("Current time: Monday 2024-01-15 02:00 PST"), user);
    assertTrue(user.contains("Acme Corp"));
    assertTrue(user.contains("Ready"), "current step label: " + user);
    assertTrue(user.contains("Event history (complete)"));
    assertFalse(user.contains("call listRunEvents"), "a complete history offers no re-read");
    assertTrue(user.contains("run created: Acme Corp"));
    assertTrue(user.contains("Workspace files: (none)"), user);
    assertTrue(toolNames(first).containsAll(
        List.of("listRunEvents", "recordAction", "publishOutput", "addNote", "reportException", "requestApproval",
            "requestElicitation", "WebFetch", "WebSearch", "Read", "Write", "Edit", "Grep", "Glob",
            "ListDirectory", "jq")));

    // round 2: the tool read the real event log for this run
    var created = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getFirst();
    var toolResult = toolResponseData(model.prompts.get(1));
    assertTrue(toolResult.contains(created.id().toString()), toolResult);
    assertTrue(toolResult.contains("Acme Corp"), toolResult);

    // the session holds the whole round-trip, system prompt excluded
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.ASSISTANT), types);

    // turn 2 replays the transcript and sends only the event delta
    runAgentService.turn(agent, run, null);
    assertEquals(3, model.prompts.size());
    var third = model.prompts.get(2);
    var replayed = third.getInstructions().stream().map(Message::getText).toList();
    assertTrue(replayed.contains("Observed: fresh run, nothing actionable yet."), "prior reply replayed");
    assertTrue(replayed.stream().anyMatch(t -> t.contains("run created: Acme Corp")), "prior user prompt replayed");
    var delta = lastUserText(third);
    assertTrue(delta.contains("Events since your last turn (complete)"), delta);
    assertFalse(delta.contains("run created:"), "already-shown events are not repeated: " + delta);

    // a read-only turn mutates nothing
    assertEquals(Run.Status.RUNNING, runRepository.findByIdThrow(run.id()).status());
    assertEquals(1, eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).size());

    // each turn billed once under its own key, the tool round's usage accumulated into the turn;
    // cached input split out, thinking billed as output
    verify(billingOperations, timeout(1000)).recordTurn(argThat(r -> r.id().equals(run.id())), eq(0), eq("scripted"),
        eq(new TurnUsage(12L, 8L, 14L)));
    verify(billingOperations, timeout(1000)).recordTurn(argThat(r -> r.id().equals(run.id())), eq(1), anyString(),
        any());
  }

  /// The failed attempt's message is stored with its cursor, so the retry's message shows no event again; it ends
  /// with the retry note.
  @Test
  void aRetryShowsNoEventTwice() {
    model.failures.set(1);
    assertThrows(RuntimeException.class, () -> runAgentService.turn(agent, run, null));
    var opening = lastUserText(model.prompts.getFirst());

    runAgentService.turn(agent, run, new Retry(2, null));

    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.USER, MessageType.ASSISTANT), types);
    var sent = model.prompts.getLast().getInstructions().stream()
        .filter(UserMessage.class::isInstance).map(Message::getText).toList();
    assertEquals(2, sent.size());
    assertEquals(opening, sent.getFirst());
    var retried = sent.getLast();
    assertFalse(retried.contains("Event history"), retried);
    assertTrue(retried.contains("## Events since your last turn (complete)\n(none)"), retried);
    assertTrue(retried.strip().endsWith("This is attempt 2 at this turn; the last attempt failed. Every tool call in "
        + "the history above already ran: do not repeat it. Continue the turn from where the history ends."), retried);
  }

  /// The turn after a failed one stores its own message, which shows the events that arrived since.
  @Test
  void theTurnAfterAFailedOneShowsTheEventsSince() {
    model.failures.set(1);
    assertThrows(RuntimeException.class, () -> runAgentService.turn(agent, run, null));
    var note = new Payload.Note("the customer replied", false);
    ingest.ingest(agent, run.id(), Types.Actor.HUMAN, note, null);
    run = runRepository.findByIdThrow(run.id());

    runAgentService.turn(agent, run, null);

    var stored = sessionService.getMessages(run.id().toString()).stream()
        .filter(UserMessage.class::isInstance).map(Message::getText).toList();
    assertEquals(2, stored.size(), "the failed turn's message and the new one");
    assertTrue(stored.getLast().contains("the customer replied"), stored.getLast());
  }

  /// A reply cut at the output-token cap fails the attempt rather than ending the turn on half an answer, and the
  /// session never stores it.
  @Test
  void aReplyCutAtTheCapFailsTheAttemptForTheLoopToRetry() {
    model.replies.add(ScriptedChatModel.CUT);
    var e = assertThrows(FailedFinishException.class, () -> runAgentService.turn(agent, run, null));
    assertEquals("Assistant stopped with MAX_TOKENS: ", e.getMessage());
    var texts = sessionService.getMessages(run.id().toString()).stream().map(Message::getText).toList();
    assertFalse(texts.contains(ScriptedChatModel.CUT.getText()));

    var result = runAgentService.turn(agent, run, new Retry(2, e.failure()));

    assertEquals("done", result.status());
    assertTrue(lastUserText(model.prompts.getLast()).contains(
        "Your last reply hit the output limit and was thrown away, so it is not in the history. Keep each reply and "
            + "each tool call's text short: build large content with a script in Bash or copy a file, write long "
            + "text in parts over several replies, and never repeat one call many times."));
  }

  /// A cut reply's complete calls are named once each, in reply order, in the retry's note.
  @Test
  void aCutReplysCallsAreNamedInTheRetryNote() {
    model.replies.add(ScriptedChatModel.CUT_CALLS);
    var e = assertThrows(FailedFinishException.class, () -> runAgentService.turn(agent, run, null));
    assertEquals(List.of("Write", "Bash"), e.failure().tools());

    runAgentService.turn(agent, run, new Retry(2, e.failure()));

    assertTrue(lastUserText(model.prompts.getLast()).contains(
        "so it is not in the history and its calls did not run: Write, Bash."));
  }

  /// A malformed tool call fails the attempt rather than ending the turn with no answer, so the loop retries it.
  @Test
  void aMalformedCallFailsTheAttemptForTheLoopToRetry() {
    model.replies.add(ScriptedChatModel.MALFORMED);
    var e = assertThrows(FailedFinishException.class, () -> runAgentService.turn(agent, run, null));
    assertEquals("Assistant stopped with MALFORMED_FUNCTION_CALL: Malformed function call: print(", e.getMessage());

    var result = runAgentService.turn(agent, run, new Retry(2, e.failure()));

    assertEquals("done", result.status());
    assertTrue(lastUserText(model.prompts.getLast()).contains(
        "could not be parsed, and was thrown away, so it is not in the history. Gemini said: Malformed function call: "
            + "print( Check the tool's argument names"));
  }

  /// An agent or project version bump between turns adds one "was edited" notice, then falls silent once
  /// acknowledged.
  @Test
  void anAgentOrProjectEditGetsOneNoticeOnTheNextTurn() {
    var notice = "the project or your definition was edited";
    runAgentService.turn(agent, run, null);
    assertFalse(lastUserText(model.prompts.getLast()).contains(notice));

    var edited = agentRepository.save(agent.bumpVersion());
    runAgentService.turn(edited, run, null);
    assertTrue(lastUserText(model.prompts.getLast()).contains(notice));

    // acknowledged — the following turn is notice-free
    runAgentService.turn(edited, run, null);
    assertFalse(lastUserText(model.prompts.getLast()).contains(notice));

    projectRepository.save(project.bumpVersion());
    runAgentService.turn(edited, run, null);
    assertTrue(lastUserText(model.prompts.getLast()).contains(notice));
    runAgentService.turn(edited, run, null);
    assertFalse(lastUserText(model.prompts.getLast()).contains(notice));
  }

  /// The project's instructions and metadata come before the agent's in the system prompt.
  @Test
  void theSystemPromptHasTheProjectBeforeTheAgent() {
    var metadata = new Document("region", "EU");
    projectRepository.save(project.withInstructions("Always reply in British English.").withMetadata(metadata));
    var withInstructions = agentRepository.save(agent.withInstructions("Onboard the vendor."));

    runAgentService.turn(withInstructions, run, null);

    var system = systemText(model.prompts.getFirst());
    var projectAt = system.indexOf("# Project: Finance ops");
    var projectInstructionsAt = system.indexOf("Always reply in British English.");
    var agentAt = system.indexOf("# Agent: Vendor onboarding");
    assertTrue(projectAt >= 0 && projectAt < projectInstructionsAt && projectInstructionsAt < agentAt, system);
    assertTrue(system.indexOf("## Project metadata") < agentAt, system);
    assertTrue(system.contains("\"region\": \"EU\""), system);
    assertTrue(system.indexOf("Onboard the vendor.") > agentAt, system);
  }

  /// `recordAction` transitions and patches metadata; landing on a terminal step closes the run, and the model
  /// sees `terminal: true` on that same tool result since there is no later turn to show it.
  @Test
  void recordActionAdvancesPatchesAndClosesTheRun() {
    model.replies.add(mkToolCall("recordAction",
        "{\"description\":\"kicked off\",\"transitionsTo\":\"%s\"}".formatted(inProgress)));
    model.replies.add(mkToolCall("recordAction",
        "{\"description\":\"finished\",\"dataSet\":{\"result\":\"ok\"},\"transitionsTo\":\"%s\"}"
            .formatted(complete)));
    model.replies.add(new AssistantMessage("Run complete."));

    runAgentService.turn(agent, run, null);

    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals(complete, reloaded.currentStepId());
    assertEquals(Run.Status.DONE, reloaded.status(), "terminal entry closed the run");
    assertEquals("ok", reloaded.working().data().get("result"));
    // the second tool result told the model the run closed — there is no later turn to show it
    var toolResult = toolResponseData(model.prompts.get(2));
    assertTrue(toolResult.contains("\"terminal\":true"), toolResult);
    assertTrue(toolResult.contains("Complete"), toolResult);
    var actions = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .filter(e -> e.eventType() == Event.EventType.ACTION).count();
    assertEquals(2, actions);
    // both tool rounds persist — the blank Gemini ids get minted, so the second round doesn't dedupe into the first
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.ASSISTANT,
        MessageType.TOOL, MessageType.ASSISTANT), types);
  }

  /// An undeclared transition 409s back as tool text; the model's corrected retry in the same round still lands.
  @Test
  void illegalTransitionComesBackAs409TextAndTheModelRecovers() {
    model.replies.add(mkToolCall("recordAction",
        "{\"description\":\"jump ahead\",\"transitionsTo\":\"%s\"}".formatted(complete)));
    model.replies.add(mkToolCall("recordAction",
        "{\"description\":\"step forward\",\"transitionsTo\":\"%s\"}".formatted(inProgress)));
    model.replies.add(new AssistantMessage("Moved to In Progress."));

    runAgentService.turn(agent, run, null);

    var rejection = toolResponseData(model.prompts.get(1));
    assertTrue(rejection.contains("No declared transition"), rejection);
    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals(inProgress, reloaded.currentStepId(), "the corrected second round landed");
    assertEquals(Run.Status.RUNNING, reloaded.status());
  }

  /// `recordAction(checklistTicks)` binds and ticks the addressed item; tick semantics are `ChecklistIngestTest`'s.
  @Test
  void checklistTicksCheckTheCurrentStepItems() {
    var ids = Steps.mkStepIds(2);
    var work = ids.getFirst();
    var done = ids.getLast();
    var steps = new Steps(work, List.of(
        new Step(work, "Work", Types.Actor.AGENT, StepGroup.IN_PROGRESS, new LinkedHashSet<>(List.of(done)), "",
            List.of("Verify invoice")),
        new Step(done, "Done", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "", List.of())));
    var checklistAgent = agentRepository.save(
        Agent.create(project.id(), "Checklist demo").withSteps(steps));
    var checklistRun = runService.createRun(checklistAgent, "CL-1", RunData.empty(), new Origin.ManualOrigin());
    model.replies.add(mkToolCall("recordAction",
        "{\"description\":\"verified the invoice\",\"checklistTicks\":[{\"stepId\":\"%s\",\"index\":0}]}"
            .formatted(work)));
    model.replies.add(new AssistantMessage("Ticked."));

    runAgentService.turn(checklistAgent, checklistRun, null);

    var items = runRepository.findByIdThrow(checklistRun.id()).checklist().get(work);
    assertTrue(items.getFirst().checked(), "the addressed item is ticked");
  }

  /// `requestApproval` ends the turn on its own round (returnDirect) and parks the run WAITING with the gate's
  /// TOOL message appended; the human's decision resumes it, delivered as the next turn's delta.
  @Test
  void approvalGateEndsTheTurnAndTheDecisionResumesIt() {
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"Approve vendor onboarding\",\"keyValueContext\":{\"vendor\":\"Acme\"},"
            + "\"recommendation\":{\"outcome\":{\"type\":\"APPROVE\"},\"confidence\":0.9,\"rationale\":\"docs check out\"}}"));

    runAgentService.turn(agent, run, null);

    // returnDirect: the gate ended the turn after a single model round, run parked WAITING
    assertEquals(1, model.prompts.size(), "no second model round after a gate");
    var waiting = runRepository.findByIdThrow(run.id());
    assertEquals(Run.Status.WAITING, waiting.status());
    assertNotNull(waiting.waitingSince());
    var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    assertEquals(Event.EventType.APPROVAL_REQUESTED, request.eventType());
    assertTrue(request.payload() instanceof Payload.ApprovalRequested(_, var kv, _, var rec)
        && "Acme".equals(kv.get("vendor")) && rec.outcome().type() == OutcomeType.APPROVE,
        "context + recommendation round-tripped into the request payload");

    // the gate's TOOL message was appended, so the transcript stays a valid sequence
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL), types);
    var gateResult = ((ToolResponseMessage) sessionService.getMessages(run.id().toString()).getLast())
        .getResponses().getFirst().responseData();
    assertTrue(gateResult.contains("WAITING"), gateResult);

    // the human decides with a transition; the next turn replays a valid transcript + the decision delta
    humanInputService.recordApprovalResponse(request.id(), new Outcome(OutcomeType.APPROVE, null, null), inProgress,
        new ObjectId());
    var resumed = runRepository.findByIdThrow(run.id());
    assertEquals(Run.Status.RUNNING, resumed.status());
    assertEquals(inProgress, resumed.currentStepId());

    model.replies.add(new AssistantMessage("Proceeding after approval."));
    runAgentService.turn(agent, resumed, null);
    var second = model.prompts.get(1);
    assertEquals(List.of(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL,
        MessageType.USER), second.getInstructions().stream().map(Message::getMessageType).toList());
    var delta = lastUserText(second);
    assertTrue(delta.contains("Events since your last turn"), delta);
    assertTrue(delta.contains("decided APPROVE"), delta);
  }

  /// `requestElicitation`'s multi-arm `Field` list binds into the domain payload; the human's answers resume
  /// the run and appear in the next turn's delta.
  @Test
  void elicitationGateRoundTripsTheFieldFormAndAnswersResume() {
    model.replies.add(mkToolCall("requestElicitation", """
        {"summary":"Need underwriting details","fields":[
          {"type":"Text","id":"email","label":"Underwriter email","required":true,"format":"EMAIL"},
          {"type":"Select","id":"decision","label":"Decision","required":true,"options":["approve","reject"]},
          {"type":"Slider","id":"risk","label":"Risk","required":true,"min":0,"max":10,"step":0.5}],
         "recommendation":[{"fieldId":"decision","value":"approve","confidence":0.8}]}"""));

    runAgentService.turn(agent, run, null);

    assertEquals(1, model.prompts.size());
    assertEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
    var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    assertTrue(request.payload() instanceof Payload.ElicitationRequested(_, _, _, var fields, var bids)
        && fields.size() == 3
        && fields.get(0) instanceof Field.Text(_, _, _, _, _, _, var format) && format == Field.TextFormat.EMAIL
        && fields.get(1) instanceof Field.Select s && List.copyOf(s.options()).equals(List.of("approve", "reject"))
        && fields.get(2) instanceof Field.Slider slider && slider.step() == 0.5
        && bids.size() == 1 && "approve".equals(bids.getFirst().value()),
        "the multi-arm Field list bound into the domain payload: " + request.payload());

    humanInputService.recordInfoResponse(request.id(),
        Map.of("email", "u@example.com", "decision", "approve", "risk", 7.0),
        null, new ObjectId());
    assertEquals(Run.Status.RUNNING, runRepository.findByIdThrow(run.id()).status());

    model.replies.add(new AssistantMessage("Got the details."));
    runAgentService.turn(agent, run, null);
    var delta = lastUserText(model.prompts.get(1));
    assertTrue(delta.contains("answers:"), delta);
  }

  /// A run file past the turn listing's cap is still shown in a request: the gate takes its path and the event
  /// holds its upload id.
  @Test
  void aRunFilePastTheListingCapIsCitedByPath() {
    var files = IntStream.rangeClosed(0, 50).mapToObj(i -> {
      var bytes = "file %d".formatted(i).getBytes(StandardCharsets.UTF_8);
      var upload = uploadService.store("test-user", new ByteArrayResource(bytes), "text/plain",
          bytes.length);
      return new Attachment(upload.id(), "f%02d.txt".formatted(i));
    }).toList();
    run = runService.createRun(agent, "Many files", new RunData(new Document(), files, ""), new Origin.ManualOrigin());
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"check the last file\",\"attachments\":[\"input/f50.txt\"]}"));

    runAgentService.turn(agent, run, null);

    var listing = lastUserText(model.prompts.getFirst());
    assertTrue(listing.contains("- input/f49.txt"), listing);
    assertFalse(listing.contains("input/f50.txt"), "past the cap of 50: " + listing);
    assertEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
    var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    var approval = assertInstanceOf(Payload.ApprovalRequested.class, request.payload());
    assertEquals(List.of(files.getLast().uploadId()), approval.attachments());
  }

  /// A gate takes an absolute path too, as `Glob` returns it: the event holds that file's upload id.
  @Test
  void aGateTakesAnAbsoluteAttachmentPath() {
    var brief = createRunWithInput("", new Document());
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"sign off\",\"attachments\":[\"%s\"]}".formatted(mkAbsolutePath("input/brief.pdf"))));

    runAgentService.turn(agent, run, null);

    var request = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    var approval = assertInstanceOf(Payload.ApprovalRequested.class, request.payload());
    assertEquals(List.of(brief.id()), approval.attachments());
  }

  /// `rel` as an absolute path in the run's workspace.
  private String mkAbsolutePath(String rel) {
    var root = Path.of(props.sandbox().workspacePath()).resolve(run.id().toString()).toAbsolutePath();
    return root.resolve(rel).toString();
  }

  /// A gate whose attachment path has no file comes back as a tool error, and no gate opens.
  @Test
  void aGateWithAnUnknownAttachmentPathIsRefused() {
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"sign off\",\"attachments\":[\"input/missing.pdf\"]}"));
    model.replies.add(new AssistantMessage("Could not attach the file."));

    runAgentService.turn(agent, run, null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("no file input/missing.pdf"), result);
    assertNotEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
  }

  /// A gate call our code refuses (reasonCode on an APPROVE) is still returnDirect, but it doesn't end the turn:
  /// the continuation hands its error back, and the corrected call opens the gate.
  @Test
  void aRefusedGateIsContinuedAndTheCorrectedCallOpensIt() {
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"sign off\",\"recommendation\":{\"outcome\":{\"type\":\"APPROVE\",\"reasonCode\":\"ok\"}}}"));
    model.replies.add(mkToolCall("requestApproval",
        "{\"summary\":\"sign off\",\"recommendation\":{\"outcome\":{\"type\":\"APPROVE\"}}}"));

    runAgentService.turn(agent, run, null);

    // one continuation carrying the refusal, then the opened gate ends the turn
    assertEquals(2, model.prompts.size());
    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("reasonCode only valid for a reject outcome"), result);
    assertEquals("requestApproval failed (1) — see its result.", lastUserText(model.prompts.get(1)));
    assertEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.USER,
        MessageType.ASSISTANT, MessageType.TOOL), types);
  }

  /// Two gate calls in one round both end the turn, but only the first reaches ingest — the second sees
  /// "a gate is open".
  @Test
  void secondGateInOneRoundIsRefused() {
    model.replies.add(mkToolCalls(
        new ToolCall("call-a", "function", "requestApproval", "{\"summary\":\"first sign-off\"}"),
        new ToolCall("call-b", "function", "requestApproval", "{\"summary\":\"second sign-off\"}")));

    runAgentService.turn(agent, run, null);

    // both calls are returnDirect, so the round still ends the turn; only the first gate landed
    assertEquals(1, model.prompts.size());
    var requests = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .filter(e -> e.eventType() == Event.EventType.APPROVAL_REQUESTED).count();
    assertEquals(1, requests, "the second gate never reached ingest");
    var responses = ((ToolResponseMessage) sessionService.getMessages(run.id().toString()).getLast()).getResponses();
    assertEquals(2, responses.size());
    assertTrue(responses.get(0).responseData().contains("WAITING"), responses.get(0).responseData());
    assertTrue(responses.get(1).responseData().contains("a gate is open"), responses.get(1).responseData());
    assertEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
  }

  /// A round mixing a gate with a non-gate call is not returnDirect: it runs normally, the gate still opens,
  /// and the later write is refused once the flag is set.
  @Test
  void mixedRoundOpensTheGateAndRefusesTheLaterCall() {
    model.replies.add(mkToolCalls(
        new ToolCall("call-a", "function", "requestApproval", "{\"summary\":\"sign off the move\"}"),
        new ToolCall("call-b", "function", "recordAction",
            "{\"description\":\"push on\",\"transitionsTo\":\"%s\"}".formatted(inProgress))));
    model.replies.add(new AssistantMessage("Waiting for approval."));

    runAgentService.turn(agent, run, null);

    // not every call is returnDirect, so it runs as a normal round: the model saw both results and replied
    assertEquals(2, model.prompts.size());
    var tool = model.prompts.get(1).getInstructions().stream().filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast).findFirst().orElseThrow();
    assertTrue(tool.getResponses().get(0).responseData().contains("WAITING"));
    assertTrue(tool.getResponses().get(1).responseData().contains("a gate is open"),
        tool.getResponses().get(1).responseData());
    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals(Run.Status.WAITING, reloaded.status(), "the gate opened");
    assertEquals(ready, reloaded.currentStepId(), "the refused action applied no transition");
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.ASSISTANT), types);
  }

  /// Write then Read round-trip on the run's workspace root, named in the system prompt; the next turn's
  /// snapshot lists the written file.
  @Test
  void filesystemToolsRoundTripOnTheRunsWorkspace() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    var file = root.resolve("notes.md");
    model.replies.add(mkToolCall("Write", "{\"filePath\":\"%s\",\"content\":\"hello workspace\"}".formatted(file)));
    model.replies.add(mkToolCall("Read", "{\"filePath\":\"%s\"}".formatted(file)));
    model.replies.add(new AssistantMessage("Wrote and read notes."));

    runAgentService.turn(agent, run, null);

    assertEquals("hello workspace", Files.readString(file), "Write landed in the run's workspace");
    var readResult = toolResponseData(model.prompts.get(2));
    assertTrue(readResult.contains("hello workspace"), readResult);
    var system = systemText(model.prompts.getFirst());
    assertTrue(system.contains(root.toString()), "the system prompt names the workspace root: " + system);

    // the next turn's snapshot lists the file
    runAgentService.turn(agent, run, null);
    var user = lastUserText(model.prompts.getLast());
    assertTrue(user.contains("Workspace files:\n- notes.md (15 B)"), user);
  }

  /// `Bash` runs in the sandbox on the run's workspace with project `env` below agent `env` below secrets below the
  /// image's own variables, secrets scrubbed from model and transcript; `attachFiles` then attaches the file it wrote.
  @Test
  void bashRunsInTheSandboxWithEnvAndSecretsAndAttachFilesAttachesItsFile() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    var value = "sk_test_12345678";
    secretRepository.insert(Secret.create("STRIPE_KEY", value, new ObjectId()));
    secretRepository.insert(Secret.create("SHARED", "sk_test_shared99", new ObjectId()));
    var projectEnv = new Document("VAT_RATE", 0.1).append("REGION", "EU").append("SHARED", "from-project");
    projectRepository.save(project.withMetadata(new Document("env", projectEnv)));
    var env = new Document("VAT_RATE", 0.2).append("SHARED", "from-agent").append("PATH", "/nowhere");
    var withEnv = agentRepository.save(agent.withMetadata(new Document("env", env)));
    model.replies
        .add(mkToolCall("Bash", "{\"command\":\"echo hi > x.md && cat x.md && echo $REGION $VAT_RATE $SHARED $PATH"
            + " && echo $STRIPE_KEY | base64; echo $STRIPE_KEY\"}"));
    model.replies.add(mkToolCall("attachFiles", "{\"paths\":[\"x.md\"],\"area\":\"OUTPUT\"}"));
    model.replies.add(new AssistantMessage("Attached it."));

    runAgentService.turn(withEnv, run, null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("bash_id"), result);
    assertTrue(result.contains("hi"), result);
    assertTrue(result.contains("EU 0.2 [secret:SHARED] /opt/venv/bin"), result);
    // both STRIPE_KEY lines of output: the base64 form and the raw one
    assertEquals(3, result.split("\\[secret:STRIPE_KEY]", -1).length, result);
    var encoded = Base64.getEncoder().encodeToString((value + "\n").getBytes(StandardCharsets.UTF_8));
    var persisted = sessionService.getMessages(run.id().toString()).stream()
        .filter(ToolResponseMessage.class::isInstance).map(ToolResponseMessage.class::cast)
        .flatMap(m -> m.getResponses().stream()).map(r -> r.responseData()).collect(Collectors.joining());
    assertTrue(persisted.contains("[secret:STRIPE_KEY]"), persisted);
    for (var text : List.of(result, persisted)) {
      assertFalse(text.contains(value), text);
      assertFalse(text.contains(encoded), text);
    }
    // the system prompt names the secrets and carries the metadata block
    var system = systemText(model.prompts.getFirst());
    assertTrue(system.contains("## Secrets"), system);
    assertTrue(system.contains("- $STRIPE_KEY"), system);
    assertFalse(system.contains(value), system);
    assertTrue(system.contains("## Your metadata"), system);
    assertTrue(system.contains("\"VAT_RATE\": 0.2"), system);

    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals(List.of("x.md"), reloaded.output().files().stream().map(a -> a.label()).toList());
    var attachResult = toolResponseData(model.prompts.get(2));
    assertEquals("[\"output/x.md\"]", attachResult);
    assertEquals("hi\n", Files.readString(root.resolve("x.md")), "the original stays");
  }

  /// `attachFiles` with publish attaches the files, then one `results_published` event lists them, as on the run.
  @Test
  void attachFilesWithPublishPublishesTheFiles() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    Files.writeString(root.resolve("summary.md"), "# Week 49");
    model.replies.add(mkToolCall("attachFiles", "{\"paths\":[\"summary.md\"],\"area\":\"WORKING\",\"publish\":true}"));
    model.replies.add(new AssistantMessage("Published."));

    runAgentService.turn(agent, run, null);

    var working = runRepository.findByIdThrow(run.id()).working().files();
    assertEquals(List.of(working), findPublished());
  }

  /// Without publish, `attachFiles` records no `results_published` event.
  @Test
  void attachFilesWithoutPublishPublishesNothing() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    Files.writeString(root.resolve("summary.md"), "# Week 49");
    model.replies.add(mkToolCall("attachFiles", "{\"paths\":[\"summary.md\"],\"area\":\"WORKING\"}"));
    model.replies.add(new AssistantMessage("Attached."));

    runAgentService.turn(agent, run, null);

    assertEquals(1, runRepository.findByIdThrow(run.id()).working().files().size());
    assertEquals(List.of(), findPublished());
  }

  /// A run another agent started attaches the files but does not publish them, and the model is told so.
  @Test
  void anAgentStartedRunAttachesButDoesNotPublish() throws IOException {
    var origin = new Origin.AgentOrigin(List.of(new Run.Parent(run.id(), agent.id())));
    run = runService.createRun(agent, "Child", RunData.empty(), origin);
    var root = workspaceService.prepare(project, agent, run).root();
    Files.writeString(root.resolve("summary.md"), "# Week 49");
    model.replies.add(mkToolCall("attachFiles", "{\"paths\":[\"summary.md\"],\"area\":\"OUTPUT\",\"publish\":true}"));
    model.replies.add(new AssistantMessage("Returned as output."));

    runAgentService.turn(agent, run, null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("the files are attached, but not published"), result);
    assertEquals(1, runRepository.findByIdThrow(run.id()).output().files().size());
    assertEquals(List.of(), findPublished());
  }

  /// The file lists of the run's `results_published` events, oldest first.
  private List<List<Attachment>> findPublished() {
    return eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .map(Event::payload)
        .<List<Attachment>> mapMulti((p, out) -> {
          if (p instanceof Payload.ResultsPublished(var files))
            out.accept(files);
        })
        .toList();
  }

  /// The first turn of a run started from a form names the form and lists its fields as `id: label`.
  @Test
  void firstTurnNamesTheStartForm() {
    var fields = List.<Field> of(new Field.Text("customer", "Customer", null, true, null, null, null));
    var form = formService.createForm(project.id(), agent.id(), "Refund request", "", fields);
    run = runService.createRun(agent, "From a form", RunData.empty(), new Origin.FormOrigin(form.id(), false));
    model.replies.add(new AssistantMessage("Observed."));

    runAgentService.turn(agent, run, null);

    var first = lastUserText(model.prompts.getFirst());
    assertTrue(first.contains("Started from form \"Refund request\". Its fields, as id: label:\n- customer: Customer"),
        first);
  }

  /// `publishOutput` writes the output text and data and removes a published file at once. The first turn shows
  /// the input; the next one shows the output and not the input again.
  @Test
  void publishOutputWritesTheOutputAndTheNextTurnShowsIt() throws IOException {
    createRunWithInput("Handle this claim", new Document("claim", "C-1"));
    var old = attach("old.txt", "old".getBytes(StandardCharsets.UTF_8), "text/plain");
    model.replies.add(mkToolCall("publishOutput", """
        {"description":"published the result","text":"# Done","dataSet":{"total":42},"removeFiles":["old.txt"]}"""));
    model.replies.add(new AssistantMessage("Published."));

    runAgentService.turn(agent, run, null);

    var first = lastUserText(model.prompts.getFirst());
    assertTrue(first.contains("Input text (the request from whoever started the run):"), first);
    assertTrue(first.contains("Handle this claim"), first);
    assertTrue(first.contains("Input data: {\"claim\": \"C-1\"}"), first);
    assertTrue(first.contains("- input/brief.pdf"), first);
    assertTrue(first.contains("- output/old.txt"), first);
    var reloaded = runRepository.findByIdThrow(run.id());
    assertEquals("# Done", reloaded.output().text());
    assertEquals(42, reloaded.output().data().get("total"));
    assertTrue(reloaded.output().files().isEmpty(), "old.txt removed");
    assertTrue(reloaded.working().data().isEmpty(), "output data is not working data");
    assertNull(uploadRepository.findByIdThrow(old.id()).owner(), "the removed file's upload is released");
    var root = workspaceService.prepare(project, agent, reloaded).root();
    assertFalse(Files.exists(root.resolve("output/old.txt")));
    var action = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).getLast();
    assertEquals("published the result", assertInstanceOf(Payload.Action.class, action.payload()).description());

    model.replies.add(new AssistantMessage("Nothing more."));
    runAgentService.turn(agent, reloaded, null);

    var second = lastUserText(model.prompts.getLast());
    assertTrue(second.contains("Output text:"), second);
    assertTrue(second.contains("# Done"), second);
    assertTrue(second.contains("Output data: {\"total\": 42}"), second);
    assertFalse(second.contains("Input data:"), "input is shown once: " + second);
  }

  /// The turn message gives the `extracted/` files as one count line, not a line each.
  @Test
  void theTurnMessageCountsExtractedCopies() {
    var docx = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    attach("brief.docx", mkDocx("quarterly brief"), docx);
    model.replies.add(new AssistantMessage("Nothing to do."));

    runAgentService.turn(agent, run, null);

    var text = lastUserText(model.prompts.getFirst());
    assertTrue(text.contains("- output/brief.docx ("), text);
    assertTrue(
        text.contains("- extracted/ — 1 text copies of run, agent and project files (extracted/<dir>/<name>.txt)"),
        text);
    assertFalse(text.contains("extracted/output/brief.docx.txt"), text);
  }

  /// `publishOutput` with nothing to change is refused, and the model sees why.
  @Test
  void publishOutputWithNothingToChangeIsRefused() {
    model.replies.add(mkToolCall("publishOutput", "{\"description\":\"nothing\"}"));
    model.replies.add(new AssistantMessage("Ok."));

    runAgentService.turn(agent, run, null);

    var first = lastUserText(model.prompts.getFirst());
    assertTrue(first.contains("Output: (nothing published yet)"), first);
    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("nothing to publish"), result);
  }

  /// `readAttachment` reads a file of the run's input by its `input/` path.
  @Test
  void readAttachmentReadsAnInputFile() {
    var brief = createRunWithInput("", new Document());
    model.replies.add(mkToolCall("readAttachment", "{\"paths\":[\"input/brief.pdf\"]}"));
    model.replies.add(new AssistantMessage("Read it."));

    runAgentService.turn(agent, run, null);

    var continuation = lastUser(model.prompts.get(1));
    var uris = continuation.getMedia().stream().map(m -> m.getData().toString()).toList();
    assertEquals(List.of(mediaUri(brief)), uris);
  }

  /// `readAttachment` takes an absolute path too, as `Glob` returns it.
  @Test
  void readAttachmentReadsAnAbsolutePath() {
    var brief = createRunWithInput("", new Document());
    model.replies
        .add(mkToolCall("readAttachment", "{\"paths\":[\"%s\"]}".formatted(mkAbsolutePath("input/brief.pdf"))));
    model.replies.add(new AssistantMessage("Read it."));

    runAgentService.turn(agent, run, null);

    var continuation = lastUser(model.prompts.get(1));
    var uris = continuation.getMedia().stream().map(m -> m.getData().toString()).toList();
    assertEquals(List.of(mediaUri(brief)), uris);
  }

  private String mediaUri(Upload u) {
    return objectStore.resolveMedia(u.objectKey(), u.contentType(), null, "f").getData().toString();
  }

  /// Files attached mid-turn are run attachments at once: one AGENT action, `readAttachment` reads them as their new
  /// uploads in the same turn, the originals stay, and the copies are on disk under `output/` already.
  @Test
  void attachFilesThenReadAttachmentInOneTurn() throws IOException {
    var root = workspaceService.prepare(project, agent, run).root();
    var photos = Files.createDirectories(root.resolve("photos"));
    Files.write(photos.resolve("a.png"), mkPng());
    Files.write(photos.resolve("b.png"), mkPng());
    model.replies.add(mkToolCall("attachFiles", "{\"paths\":[\"photos/a.png\",\"photos/b.png\"],\"area\":\"OUTPUT\"}"));
    model.replies.add(mkToolCall("readAttachment", "{\"paths\":[\"output/a.png\",\"output/b.png\"]}"));
    model.replies.add(new AssistantMessage("Saw both."));

    runAgentService.turn(agent, run, null);

    var uploads = runRepository.findByIdThrow(run.id()).output().files().stream()
        .map(a -> uploadRepository.findByIdThrow(a.uploadId()))
        .toList();
    assertEquals(2, uploads.size());
    var attachResult = toolResponseData(model.prompts.get(1));
    assertTrue(attachResult.contains("output/a.png") && attachResult.contains("output/b.png"), attachResult);
    uploads.forEach(u -> assertFalse(attachResult.contains(u.id().toHexString()), attachResult));
    var actions = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .filter(e -> e.source() == Types.Actor.AGENT
            && e.payload() instanceof Payload.Action a && a.description().equals("Attached 2 file(s)"))
        .toList();
    assertEquals(1, actions.size());
    // readAttachment's continuation carries both new uploads
    var continuation = lastUser(model.prompts.get(2));
    assertEquals("Attached 2 file(s), read 1: output/a.png, output/b.png", continuation.getText());
    var uris = continuation.getMedia().stream().map(m -> m.getData().toString()).toList();
    assertEquals(uploads.stream().map(this::mediaUri).toList(), uris);
    assertTrue(Files.exists(photos.resolve("a.png")), "the originals stay");
    assertTrue(Files.exists(root.resolve("output/a.png")), "synced in the same turn");
    assertTrue(Files.exists(root.resolve("output/b.png")), "synced in the same turn");
  }

  /// `startRuns` starts one run of another agent of the project per entry, each with its own input and its own copy
  /// of the workspace file it names; the caller records the call once and the model gets ids, not output.
  @Test
  void startRunsStartsOneRunPerEntryWithItsInputFile() throws IOException {
    var research = agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    var root = workspaceService.prepare(project, agent, run).root();
    var brief = root.resolve("brief.md");
    Files.writeString(brief, "check the vendor");
    // the name in another case; one path relative, one absolute
    model.replies.add(mkToolCall("startRuns", """
        {"agent":"vendor RESEARCH","runs":[
          {"name":"Acme EU","text":"Research the EU entity","data":{"region":"EU"},"files":["brief.md"]},
          {"name":"Acme US","files":["%s"]}]}""".formatted(brief)));
    model.replies.add(new AssistantMessage("Started two."));

    runAgentService.turn(agent, run, null);

    var children = runRepository.findByAgentId(research.id()).stream()
        .collect(Collectors.toMap(Run::name, r -> r));
    assertEquals(Set.of("Acme EU", "Acme US"), children.keySet());
    var eu = children.get("Acme EU");
    var us = children.get("Acme US");
    assertInstanceOf(Origin.AgentOrigin.class, eu.origin());
    assertEquals(run.id(), eu.origin().parents().getFirst().runId());
    assertEquals("Research the EU entity", eu.input().text());
    assertEquals("EU", eu.input().data().getString("region"));
    assertEquals("", us.input().text());
    assertTrue(us.input().data().isEmpty());
    // each run has its own upload of the file, claimed for that run
    for (var child : children.values()) {
      var file = child.input().files().getFirst();
      assertEquals("brief.md", file.label());
      assertEquals(child.id(),
          assertInstanceOf(Owner.Run.class, uploadRepository.findByIdThrow(file.uploadId()).owner()).runId());
    }
    assertNotEquals(eu.input().files().getFirst().uploadId(), us.input().files().getFirst().uploadId());
    // the caller: one call event, and none of its own files changed
    var calls = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .map(Event::payload).filter(Payload.RunsStarted.class::isInstance).map(Payload.RunsStarted.class::cast)
        .toList();
    assertEquals(1, calls.size());
    assertEquals("Vendor research", calls.getFirst().agentName());
    assertEquals(Set.of(eu.id(), us.id()), Set.copyOf(calls.getFirst().runIds()));
    assertTrue(runRepository.findByIdThrow(run.id()).working().files().isEmpty());
    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains(eu.id().toString()) && result.contains(us.id().toString()), result);
  }

  /// An agent name that is not in the project comes back as error text, and no call is recorded.
  @Test
  void startRunsWithAnUnknownAgentIsErrorText() {
    model.replies.add(mkToolCall("startRuns", "{\"agent\":\"Nope\",\"runs\":[{\"name\":\"A\"}]}"));

    runAgentService.turn(agent, run, null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("no agent named Nope in this project"), result);
    var recorded = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited()).stream()
        .anyMatch(e -> e.payload() instanceof Payload.RunsStarted);
    assertFalse(recorded);
  }

  /// A `startRuns` call with `wait` records the strategy, opens the join, and parks the run: a later call in the
  /// round is refused, and the model is told to end its turn.
  @Test
  void startRunsWithWaitOpensTheJoinAndRefusesALaterCall() {
    var research = agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    model.replies.add(mkToolCalls(
        new ToolCall("call-a", "function", "startRuns",
            "{\"agent\":\"Vendor research\",\"runs\":[{\"name\":\"Acme EU\"}],\"wait\":\"ALL\"}"),
        new ToolCall("call-b", "function", "addNote", "{\"message\":\"meanwhile\",\"notifyMembers\":false}")));
    model.replies.add(new AssistantMessage("Waiting for the research."));

    runAgentService.turn(agent, run, null);

    var child = runRepository.findByAgentId(research.id()).getFirst();
    var started = eventRepository.findByRunIdAndEventTypeIn(run.id(), Set.of(EventType.RUNS_STARTED)).getFirst();
    assertEquals(Run.JoinStrategy.ALL, ((Payload.RunsStarted) started.payload()).joinStrategy());
    var join = Objects.requireNonNull(runRepository.findByIdThrow(run.id()).join());
    assertEquals(new Run.Join(started.id(), research.id(), Run.JoinStrategy.ALL, List.of(child.id())), join);
    var tool = model.prompts.get(1).getInstructions().stream().filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast).findFirst().orElseThrow();
    assertTrue(tool.getResponses().get(0).responseData().contains("end your turn"));
    assertTrue(tool.getResponses().get(1).responseData().contains("the run is parked"),
        tool.getResponses().get(1).responseData());
    assertTrue(eventRepository.findByRunIdAndEventTypeIn(run.id(), Set.of(EventType.NOTE)).isEmpty());
  }

  /// After a wait ends, the next turn shows each run's outcome and output, and its output files are in
  /// `runs/<runId>/`.
  @Test
  void afterAJoinTheTurnShowsEachRunsOutputAndTheWorkspaceHasItsFiles() throws IOException {
    var research = agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    var child = joinChildWithReport(research);

    // the loop reads the run again before each turn
    var joined = runRepository.findByIdThrow(run.id());
    runAgentService.turn(agent, joined, null);

    var user = lastUserText(model.prompts.getFirst());
    assertTrue(user.contains("Acme EU (%s): DONE (COMPLETE)".formatted(child.id())), user);
    assertTrue(user.contains("Acme EU is clear"), user);
    assertTrue(user.contains("\"verdict\""), user);
    assertTrue(user.contains("runs/%s/report.md".formatted(child.id())), user);
    var root = workspaceService.prepare(project, agent, joined).root();
    assertEquals("# Acme EU\nall clear", Files.readString(root.resolve("runs/%s/report.md".formatted(child.id()))));
  }

  /// The parent keeps its own copy of a child's file: deleting the child, and its upload, leaves the parent's intact.
  @Test
  void theParentsCopyOfAChildsFileOutlivesTheChild() throws IOException {
    var research = agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    var child = joinChildWithReport(research);
    var source = runRepository.findByIdThrow(child.id()).output().files().getFirst();
    var copy = runRepository.findByIdThrow(run.id()).childOutputs().getFirst().output().files().getFirst();
    assertNotEquals(source.uploadId(), copy.uploadId());
    assertEquals(run.id(),
        assertInstanceOf(Owner.Run.class, uploadRepository.findByIdThrow(copy.uploadId()).owner()).runId());

    // the sweep's work on the released source, done by hand: the test clock never passes its deadline
    runService.deleteRun(child.id());
    var released = uploadRepository.findByIdThrow(source.uploadId());
    objectStore.delete(released.objectKey());
    uploadRepository.delete(released);
    workspaceService.remove(run);

    var joined = runRepository.findByIdThrow(run.id());
    var root = workspaceService.prepare(project, agent, joined).root();
    assertEquals("# Acme EU\nall clear", Files.readString(root.resolve("runs/%s/report.md".formatted(child.id()))));
  }

  /// Deleting the parent releases its copies of the children's files, as it does its own.
  @Test
  void deletingTheParentReleasesItsCopies() {
    var research = agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    joinChildWithReport(research);
    var copy = runRepository.findByIdThrow(run.id()).childOutputs().getFirst().output().files().getFirst();

    runService.deleteRun(run.id());

    var released = uploadRepository.findByIdThrow(copy.uploadId());
    assertNull(released.owner());
    assertNotNull(released.expiresAt());
  }

  /// Start one `research` run that waits, have it publish `report.md` and finish, and wait for the join to close.
  private Run joinChildWithReport(Agent research) {
    var starts = List.of(new ChildStart("Acme EU", RunData.empty()));
    var child = ingest.startChildRuns(agent, run, research, starts, Run.JoinStrategy.ALL).getFirst();
    var bytes = "# Acme EU\nall clear".getBytes(StandardCharsets.UTF_8);
    var upload = uploadService.store("test-user", new ByteArrayResource(bytes), "text/markdown",
        bytes.length);
    var output = new OutputPatch(new MetadataPatch(new Document("verdict", "clear"), new Document(), List.of()),
        List.of(new Attachment(upload.id(), "report.md")), List.of(), "Acme EU is clear");
    var childInProgress = research.steps().findStepByLabel("In Progress").orElseThrow().id();
    var childComplete = research.steps().findStepByLabel("Complete").orElseThrow().id();
    ingest.ingest(research, child.id(), Types.Actor.AGENT,
        new Payload.Action("researched", new Document(), WorkingPatch.empty(), output, List.of()), childInProgress);
    ingest.ingest(research, child.id(), Types.Actor.AGENT,
        new Payload.Action("done", new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()),
        childComplete);
    awaitJoinClosed(run.id());
    return child;
  }

  /// Poll until the run's wait ends: the join runs on an async listener thread.
  private void awaitJoinClosed(ObjectId runId) {
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (runRepository.findByIdThrow(runId).waitsForRuns())
        Thread.sleep(25);
    });
  }

  /// Gemini rejects a tool schema with `$defs`, which the generator writes when a type repeats: `startRuns` has
  /// none, and a run entry requires only its name.
  @Test
  void theStartRunsSchemaHasNoDefsAndRequiresOnlyTheName() {
    runAgentService.turn(agent, run, null);

    var options = (ToolCallingChatOptions) Objects.requireNonNull(model.prompts.getFirst().getOptions());
    var schema = options.getToolCallbacks().stream().map(ToolCallback::getToolDefinition)
        .filter(d -> d.name().equals("startRuns")).findFirst().orElseThrow().inputSchema();
    assertFalse(schema.contains("$defs"), schema);
    assertTrue(schema.contains("ANY_SUCCESSFUL"), schema);
    var required = JsonMapper.shared().readTree(schema).at("/properties/runs/items/required");
    assertEquals("[\"name\"]", required.toString(), schema);
  }

  /// The system prompt lists the project's other agents by name, sorted, and never the run's own; with none, the
  /// section is left out.
  @Test
  void theSystemPromptListsTheOtherAgentsOfTheProject() {
    runAgentService.turn(agent, run, null);
    assertFalse(systemText(model.prompts.getLast()).contains("## Other agents in this project"));

    agentRepository.insert(Agent.create(project.id(), "Vendor research"));
    agentRepository.insert(Agent.create(project.id(), "Audit"));
    runAgentService.turn(agent, run, null);

    var system = systemText(model.prompts.getLast());
    var section = system.substring(system.indexOf("## Other agents in this project"));
    assertTrue(section.contains("- Audit\n- Vendor research\n"), section);
    assertFalse(section.contains("- Vendor onboarding"), section);
  }

  /// A tool path outside the workspace root comes back as "Access denied" text, not an exception.
  @Test
  void aPathOutsideTheWorkspaceComesBackAsErrorText() {
    model.replies.add(mkToolCall("Grep", "{\"pattern\":\"root\",\"path\":\"/etc\"}"));

    runAgentService.turn(agent, run, null);

    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("Access denied"), result);
  }

  /// `readAttachment` ends its call (returnDirect); one continuation carries every path as its own store media part,
  /// and the transcript persists and replays the media.
  @Test
  void readAttachmentAttachesSeveralFilesOnOneContinuation() {
    var pdf = attach("brief.pdf", "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), "application/pdf");
    var png = attach("photo.png", mkPng(), "image/png");
    model.replies
        .add(mkToolCall("readAttachment", "{\"paths\":[\"output/brief.pdf\",\"output/photo.png\"]}"));
    model.replies.add(new AssistantMessage("Read both."));

    runAgentService.turn(agent, run, null);

    // returnDirect ended call 1; call 2 is the continuation carrying the store media parts
    assertEquals(2, model.prompts.size());
    var toolResult = toolResponseData(model.prompts.get(1));
    assertTrue(toolResult.contains("attaching output/brief.pdf"), toolResult);
    var continuation = lastUser(model.prompts.get(1));
    assertEquals("Attached 2 file(s), read 1: output/brief.pdf, output/photo.png", continuation.getText());
    assertEquals("application/pdf", continuation.getMedia().getFirst().getMimeType().toString());
    var uris = continuation.getMedia().stream().map(m -> m.getData().toString()).toList();
    assertEquals(List.of(mediaUri(pdf), mediaUri(png)), uris);
    // the transcript holds the read's TOOL result then the media user message, and replays the media
    var messages = sessionService.getMessages(run.id().toString());
    assertEquals(List.of(MessageType.USER, MessageType.ASSISTANT, MessageType.TOOL, MessageType.USER,
        MessageType.ASSISTANT), messages.stream().map(Message::getMessageType).toList());
    assertEquals(2, ((UserMessage) messages.get(3)).getMedia().size(), "media survives the session codec");
  }

  /// One bad path in the list attaches nothing, and the continuation hands the error back.
  @Test
  void readAttachmentWithOneBadPathAttachesNothing() {
    attach("brief.pdf", "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), "application/pdf");
    model.replies
        .add(mkToolCall("readAttachment", "{\"paths\":[\"output/brief.pdf\",\"output/missing.pdf\"]}"));
    model.replies.add(new AssistantMessage("Fixing the path."));

    runAgentService.turn(agent, run, null);

    assertEquals(2, model.prompts.size());
    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("no file output/missing.pdf"), result);
    var continuation = lastUser(model.prompts.get(1));
    assertEquals("readAttachment failed (1) — see its result.", continuation.getText());
    assertTrue(continuation.getMedia().isEmpty());
  }

  /// Past `MAX_CONTINUATIONS` continuations, the file is withheld with a cap notice instead of another
  /// media continuation, so the turn ends on text, not a dangling promise.
  @Test
  void readAttachmentPastTheCapIsWithheldAndTheModelTold() {
    attach("brief.pdf", "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), "application/pdf");
    var max = RunAgentService.MAX_CONTINUATIONS;
    for (var i = 0; i <= max; i++)
      model.replies.add(mkToolCall("readAttachment", "{\"paths\":[\"output/brief.pdf\"]}"));

    runAgentService.turn(agent, run, null);

    // max reads each get a media continuation; read max+1 gets a media-less one saying so
    assertEquals(2 + max, model.prompts.size(), "opening call + max media continuations + the cap notice");
    var notice = lastUser(model.prompts.getLast());
    assertTrue(notice.getText().startsWith("readAttachment cap reached"), notice.getText());
    assertTrue(notice.getMedia().isEmpty(), "the file past the cap is withheld");
    var types = sessionService.getMessages(run.id().toString()).stream().map(Message::getMessageType).toList();
    assertEquals(MessageType.ASSISTANT, types.getLast(), "the turn ends on the model's text, not a dangling promise");
  }

  /// A gate alongside `readAttachment` in the same round wins: the turn ends with both returnDirect results
  /// appended, no read continuation.
  @Test
  void aGateInTheSameRoundAsAReadEndsTheTurnWithoutContinuation() {
    attach("brief.pdf", "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), "application/pdf");
    model.replies.add(mkToolCalls(
        new ToolCall("call-a", "function", "requestApproval", "{\"summary\":\"sign off\"}"),
        new ToolCall("call-b", "function", "readAttachment", "{\"paths\":[\"output/brief.pdf\"]}")));

    runAgentService.turn(agent, run, null);

    assertEquals(1, model.prompts.size(), "the gate wins — no continuation");
    assertEquals(Run.Status.WAITING, runRepository.findByIdThrow(run.id()).status());
    var responses = ((ToolResponseMessage) sessionService.getMessages(run.id().toString()).getLast()).getResponses();
    assertEquals(2, responses.size(), "both returnDirect results appended");
  }

  /// `readAttachment` in a round with a non-returnDirect call runs as a normal tool: marker text only,
  /// no media continuation.
  @Test
  void readAttachmentInAMixedRoundIsPlainToolTextWithoutMedia() {
    attach("brief.pdf", "%PDF-1.4 fake".getBytes(StandardCharsets.UTF_8), "application/pdf");
    model.replies.add(mkToolCalls(
        new ToolCall("call-a", "function", "readAttachment", "{\"paths\":[\"output/brief.pdf\"]}"),
        new ToolCall("call-b", "function", "addNote", "{\"message\":\"reading\",\"notifyMembers\":false}")));
    model.replies.add(new AssistantMessage("Noted."));

    runAgentService.turn(agent, run, null);

    // not every call was returnDirect: a normal round, the model saw the marker text and replied
    assertEquals(2, model.prompts.size());
    assertTrue(toolResponseData(model.prompts.get(1)).contains("attaching output/brief.pdf"));
    assertTrue(lastUser(model.prompts.get(1)).getMedia().isEmpty(), "no continuation — no media");
  }

  /// A non-PDF/image target is refused as a tool error, and the continuation still reaches the model so a
  /// read-only turn doesn't park silently on an unkept promise.
  @Test
  void readAttachmentOnATextFileIsRefusedAndTheModelStillSeesTheError() {
    attach("notes.txt", "plain notes".getBytes(StandardCharsets.UTF_8), "text/plain");
    model.replies.add(mkToolCall("readAttachment", "{\"paths\":[\"output/notes.txt\"]}"));
    model.replies.add(new AssistantMessage("Reading it with Read instead."));

    runAgentService.turn(agent, run, null);

    // the error is returnDirect too, so the continuation exists purely to hand it back to the model
    assertEquals(2, model.prompts.size());
    var result = toolResponseData(model.prompts.get(1));
    assertTrue(result.contains("only PDF and images"), result);
    var continuation = lastUser(model.prompts.get(1));
    assertEquals("readAttachment failed (1) — see its result.", continuation.getText());
    assertTrue(continuation.getMedia().isEmpty());
  }

  /// A delta of exactly the cap is complete and offers no re-read; one past it, on any turn, shows the cap and
  /// points listRunEvents past the last shown event — the shown prefix is the oldest, so the rest come later.
  @Test
  void onlyADeltaPastTheCapIsIncomplete() {
    var cap = props.recentEvents();
    // the run's creation event plus cap - 1 notes fill the first turn's history exactly
    for (var i = 1; i < cap; i++)
      ingest.ingest(agent, run.id(), Types.Actor.AGENT, new Payload.Note("note %d".formatted(i), false), null);
    model.replies.add(new AssistantMessage("Observed."));
    runAgentService.turn(agent, run, null);

    var first = lastUserText(model.prompts.getLast());
    assertTrue(first.contains("Event history (complete)"), first);
    assertFalse(first.contains("call listRunEvents"), first);

    for (var i = 0; i <= cap; i++)
      ingest.ingest(agent, run.id(), Types.Actor.AGENT, new Payload.Note("more %d".formatted(i), false), null);
    model.replies.add(new AssistantMessage("Observed again."));
    runAgentService.turn(agent, run, null);

    var later = lastUserText(model.prompts.getLast());
    var events = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.unlimited());
    var lastShown = events.get(events.size() - 2).id();
    assertTrue(later.contains("Events since your last turn (first %d)".formatted(cap)), later);
    assertTrue(later.contains("call listRunEvents with afterEventId %s".formatted(lastShown)), later);

    // a first turn past the cap is labelled the same way — rendered directly, as one turn can't be first twice
    var shown = events.subList(0, cap);
    var step = agent.currentStepOf(run);
    var workspace = workspaceService.prepare(project, agent, run);
    var now = ZonedDateTime.now(clock);
    var firstTurn = templates
        .promptsAgentTurn(now, run, step, shown, true, false, false, workspace, null, project.scratchPad(), null)
        .render();
    assertTrue(firstTurn.contains("Event history (first %d)".formatted(cap)), firstTurn);
    assertTrue(firstTurn.contains("call listRunEvents with afterEventId %s".formatted(shown.getLast().id())),
        firstTurn);
  }

  /// The turn message shows the pad as the turn began, and the model's updateScratchPad call writes it.
  @Test
  void scratchPadShowsInTheTurnAndTheToolWritesIt() {
    projectRepository.save(project.withScratchPad(new Document("seen", 3)));
    model.replies.add(mkToolCall("updateScratchPad", "{\"set\":{\"last\":\"acme\"},\"inc\":{\"seen\":1}}"));
    model.replies.add(new AssistantMessage("Noted."));

    runAgentService.turn(agent, run, null);

    var user = lastUserText(model.prompts.getFirst());
    assertTrue(user.contains("Scratch pad (shared by every agent of this project, as this turn began): {\"seen\": 3}"),
        user);
    var pad = projectRepository.findByIdThrow(project.id()).scratchPad();
    assertEquals(new Document("seen", 4).append("last", "acme"), pad);
  }

  /// The system prompt lists the project's tables; an upsertRow then a findRows by the table's name round-trip the
  /// row,
  /// and the next turn lists the fields it wrote.
  @Test
  void tablesShowInTheSystemPromptAndTheToolsRoundTripARow() {
    tableService.createTable(project.id(), "Seen listings", "One row per listing", "listing_id");
    model.replies.add(mkToolCall("upsertRow",
        "{\"table\":\"Seen listings\",\"data\":{\"listing_id\":\"a1\",\"price\":90}}"));
    model.replies.add(mkToolCall("findRows",
        "{\"table\":\"Seen listings\",\"filter\":\"{\\\"price\\\": {\\\"$lt\\\": 100}}\"}"));
    model.replies.add(new AssistantMessage("Recorded."));

    runAgentService.turn(agent, run, null);

    var system = systemText(model.prompts.getFirst());
    var section = system.substring(system.indexOf("## Tables in this project"));
    assertTrue(
        section.startsWith("## Tables in this project\n- Seen listings — key field listing_id. Use: One row per "
            + "listing\n"),
        section);
    var found = toolResponseData(model.prompts.get(2));
    assertTrue(found.contains("a1") && found.contains("90") && found.contains("results/findRows_1.json"), found);

    model.replies.add(new AssistantMessage("Nothing new."));
    runAgentService.turn(agent, run, null);
    var next = systemText(model.prompts.getLast());
    assertTrue(next.contains(". Fields seen in its rows: listing_id, price\n"), next);
  }

  /// An aggregateRows call by the table's name saves the group counts to its result file.
  @Test
  void aggregateRowsSavesTheResult() {
    var table = tableService.createTable(project.id(), "Approved", "", "listing_id");
    var brands = List.of("rolex", "rolex", "omega");
    for (var i = 0; i < brands.size(); i++)
      tableService.insertRows(table,
          List.of(new Document("listing_id", "a%d".formatted(i)).append("brand", brands.get(i))));
    model.replies.add(mkToolCall("aggregateRows", """
        {"table":"Approved","pipeline":"[{\\"$group\\": {\\"_id\\": \\"$brand\\", \\"n\\": {\\"$sum\\": 1}}}, \
        {\\"$sort\\": {\\"n\\": -1}}]"}"""));
    model.replies.add(new AssistantMessage("Counted."));

    runAgentService.turn(agent, run, null);

    var found = toolResponseData(model.prompts.get(1));
    assertTrue(found.contains("results/aggregateRows_1.json") && found.contains("{\"_id\":\"rolex\",\"n\":2}"),
        found);
  }

  /// A model reply asking for `tool` with the given JSON arguments — id blank, as Gemini sends them.
  public static AssistantMessage mkToolCall(String tool, String arguments) {
    return mkToolCalls(new ToolCall("", "function", tool, arguments));
  }

  /// A model reply carrying several tool calls in one (parallel) round.
  private static AssistantMessage mkToolCalls(ToolCall... calls) {
    return AssistantMessage.builder().toolCalls(List.of(calls)).build();
  }

  /// Text of the newest user message in the prompt — the current turn's, after any replayed history.
  static String lastUserText(Prompt prompt) {
    return lastUser(prompt).getText();
  }

  /// The newest user message in the prompt, media included.
  static UserMessage lastUser(Prompt prompt) {
    return prompt.getInstructions().reversed().stream()
        .filter(UserMessage.class::isInstance).map(UserMessage.class::cast).findFirst().orElseThrow();
  }

  /// The system prompt's text.
  public static String systemText(Prompt prompt) {
    return prompt.getInstructions().stream().filter(SystemMessage.class::isInstance).findFirst().orElseThrow()
        .getText();
  }

  /// Names of the tools offered on the prompt's options.
  public static List<String> toolNames(Prompt prompt) {
    var options = (ToolCallingChatOptions) Objects.requireNonNull(prompt.getOptions());
    return options.getToolCallbacks().stream().map(ToolCallback::getToolDefinition).map(d -> d.name()).toList();
  }

  /// The freshest tool result the framework fed back on the follow-up prompt (replayed ones precede it).
  public static String toolResponseData(Prompt prompt) {
    var tool = prompt.getInstructions().reversed().stream().filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast).findFirst().orElseThrow();
    return tool.getResponses().getFirst().responseData();
  }

  /// The per-tool cap shrunk to 1 so a single parallel round breaches it — its own context via the override.
  @Nested
  @TestPropertySource(properties = "spring.ai.tools.limits.max-calls-per-tool-default=1")
  class ToolLimit {

    /// The breach reaches the model as Spring AI's text plus the per-tool guidance; the turn ends normally and
    /// reports the limit hit.
    @Test
    void limitBreachReachesTheModelWithTheGuidance() {
      model.replies.add(mkToolCalls(
          new ToolCall("", "function", "addNote", "{\"message\":\"one\",\"notifyMembers\":false}"),
          new ToolCall("", "function", "addNote", "{\"message\":\"two\",\"notifyMembers\":false}")));
      model.replies.add(new AssistantMessage("Noted."));

      var result = runAgentService.turn(agent, run, null);

      assertTrue(result.limitHit(), "the loop must turn this run again");
      assertEquals("Noted.", result.status());
      assertEquals(2, model.prompts.size(), "the turn ended on the text reply");
      var tool = model.prompts.get(1).getInstructions().reversed().stream()
          .filter(ToolResponseMessage.class::isInstance)
          .map(ToolResponseMessage.class::cast).findFirst().orElseThrow();
      var responses = tool.getResponses();
      assertEquals(2, responses.size());
      assertTrue(responses.getFirst().responseData().matches("\"[0-9a-f]{24}\""), "the first call ran");
      assertEquals(
          "Tool call limit (1) exceeded for tool 'addNote'. No further calls to this tool are allowed in this turn. %s"
              .formatted(AgentPrompts.LIMIT_PER_TOOL),
          responses.getLast().responseData());
    }
  }
}
