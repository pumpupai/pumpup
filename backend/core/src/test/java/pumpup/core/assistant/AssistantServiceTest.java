package pumpup.core.assistant;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunAgentServiceTest;
import pumpup.core.agent.RunAgentServiceTest.ScriptedChatModel;
import pumpup.core.integration.FakeMcpServer;
import pumpup.core.upload.UploadService;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.Types.Attachment;
import pumpup.core.assistant.AssistantService.ChatAuthor;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.integration.Secret;
import pumpup.domain.integration.SecretRepository;
import pumpup.external.GitHubSkills;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.config.CoreTestConfig;
import pumpup.core.summary.SummaryService;
import pumpup.core.assistant.AssistantService.ChatLine;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/// A chat turn on the scripted model: tool lines then the reply, kept per project, one turn per project at a time.
@Import(RunAgentServiceTest.ScriptedModel.class)
class AssistantServiceTest extends BaseIntegrationTest {

  @Autowired
  AssistantService chat;
  @Autowired
  ScriptedChatModel model;
  @Autowired
  @Qualifier("agentSessionService")
  SessionService sessionService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  ProjectService projectService;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  SecretRepository secretRepository;
  @Autowired
  UploadService uploadService;
  // a turn's summary thread would take the scripted replies
  @MockitoBean
  SummaryService summaryService;
  // the Pump Up skills are on by default; a turn must not download them
  @MockitoBean
  GitHubSkills gitHubSkills;

  private Tenant tenant;
  private User owner;
  private Project project;
  private final List<ChatLine.ToolCalled> lines = new CopyOnWriteArrayList<>();

  /// A fresh tenant and a project the caller owns, and the scripted model's queues cleared.
  @BeforeEach
  void setUp() throws IOException {
    tenant = authAsAgent();
    // a real user: a turn names its sender
    owner = mkUser(tenant, "owner");
    setUserAuth(owner, Role.MEMBER);
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, owner.id()));
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
    doThrow(new IOException("offline")).when(gitHubSkills).findRepo(anyString(), anyString(), any());
  }

  /// Send `text` on the project's chat as the caller, with the tool lines collected; the reply ends the stream.
  private ChatLine.Replied doSend(String text) {
    var emitted = doStream(UUID.randomUUID(), text, List.of());
    emitted.stream().filter(ChatLine.ToolCalled.class::isInstance).map(ChatLine.ToolCalled.class::cast)
        .forEach(lines::add);
    return assertInstanceOf(ChatLine.Replied.class, emitted.getLast());
  }

  /// `text` with `files` as the history shows the owner's message, at the epoch as [#mkTimeless] sets it.
  private ChatLine.Sent mkSent(String text, String... files) {
    return new ChatLine.Sent(new ChatAuthor(owner.id(), owner.fullName()), text, List.of(files), Instant.EPOCH);
  }

  /// A reply at the epoch, as [#mkTimeless] sets it.
  static ChatLine.Replied mkReplied(String text) {
    return new ChatLine.Replied(text, Instant.EPOCH);
  }

  /// `lines` with every time set to the epoch, to compare them.
  static List<ChatLine> mkTimeless(List<ChatLine> lines) {
    return lines.stream().map(line -> switch (line) {
      case ChatLine.Sent s -> (ChatLine) new ChatLine.Sent(s.author(), s.text(), s.files(), Instant.EPOCH);
      case ChatLine.Replied rep -> new ChatLine.Replied(rep.text(), Instant.EPOCH);
      case ChatLine.ToolCalled _,ChatLine.Failed _,ChatLine.Stopped _ -> line;
    }).toList();
  }

  /// The lines of turn `turnId`'s stream with `files`; it runs on the timeout's own thread, so it carries the caller's
  /// auth there.
  private List<ChatLine> doStream(UUID turnId, String text, List<Attachment> files) {
    var emitted = new CopyOnWriteArrayList<ChatLine>();
    var auth = SecurityContextHolder.getContext().getAuthentication();
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      AuthUtils.setNewAuthFromEmpty(auth);
      chat.streamTurn(project.id(), turnId, text, files, emitted::add);
      // the turn's thread ends a moment after its end line; the next turn is refused while it is alive
      Thread.sleep(100);
    });
    return emitted;
  }

  /// One turn with a tool call sends the call's line, then answers; the history holds the message, the call with its
  /// reason and the reply, and the tool never sees the reason.
  @Test
  void aTurnSendsToolLinesThenRepliesAndIsKept() {
    model.replies.add(RunAgentServiceTest.mkToolCall("listRuns", "{\"reason\":\"Reading the runs\"}"));
    model.replies.add(new AssistantMessage("No runs yet."));

    var replied = doSend("How are the runs going?");

    assertEquals("No runs yet.", replied.text());
    assertEquals(List.of(new ChatLine.ToolCalled("listRuns", "Reading the runs")), lines);
    assertTrue(model.prompts.getFirst().getSystemMessage().getText().contains("You are the Pump Up project builder"));
    var result = findToolResult(model.prompts.getLast());
    assertTrue(result.contains("\"items\":[]"), result);

    var history = chat.history(project.id());
    assertEquals(List.of(mkSent("How are the runs going?"), new ChatLine.ToolCalled("listRuns", "Reading the runs"),
        mkReplied("No runs yet.")), mkTimeless(history));
  }

  /// The chat has the agent's web tools, each taking a reason so its call shows as a line.
  @Test
  void theChatCanSearchAndFetchTheWeb() {
    model.replies.add(new AssistantMessage("Hello."));

    doSend("Hi");

    var options = (ToolCallingChatOptions) Objects.requireNonNull(model.prompts.getFirst().getOptions());
    var defs = options.getToolCallbacks().stream().map(ToolCallback::getToolDefinition).toList();
    for (var name : List.of("WebSearch", "WebFetch")) {
      var def = defs.stream().filter(d -> d.name().equals(name)).findFirst().orElseThrow();
      assertTrue(def.inputSchema().contains("\"reason\""), def.inputSchema());
    }
  }

  /// Each turn brings the Playbook summaries up to date once it ends.
  @Test
  void aTurnRefreshesTheSummaries() {
    model.replies.add(new AssistantMessage("Hello."));

    doSend("Hi");

    verify(summaryService, timeout(1000)).refresh(project.id());
  }

  /// The system prompt holds the docs index and ends in the project now: its own agents, the tenant's connections with
  /// the
  /// bound one marked, and the tenant's secret names; never another project's agent or another tenant's connection or
  /// secret.
  @Test
  void theSystemPromptHoldsTheProjectNow() {
    var userId = AuthUtils.getPrincipal().userId();
    agentRepository.insert(Agent.create(project.id(), "Triage"));
    var other = projectRepository.insert(Project.create("Finance", Project.DEFAULT_ICON, userId));
    agentRepository.insert(Agent.create(other.id(), "Payables bot"));
    var linear = mcpConnectionRepository.insert(
        McpConnection.createWithOAuth("linear", "linear", "https://mcp.linear.test/mcp", new ObjectId()));
    projectService.updateMcpConnections(project.id(), _ -> Set.of(linear.id()));
    secretRepository.insert(Secret.create("STRIPE_KEY", "sk_test_12345678", new ObjectId()));
    model.replies.add(new AssistantMessage("Hello."));

    doSend("Hi");

    var system = model.prompts.getFirst().getSystemMessage().getText();
    assertAll(
        () -> assertTrue(system.contains("### Agent: Triage ("), system),
        () -> assertFalse(system.contains("Payables bot"), "another project's agent"),
        () -> assertTrue(system.contains("- linear (%s) — PENDING, added to this project".formatted(linear.id())),
            system),
        () -> assertTrue(system.contains("- STRIPE_KEY"), system),
        () -> assertTrue(system.contains(CoreTestConfig.DOCS_INDEX), "the docs index"));
  }

  /// A bound connection's tools stay hidden until `toolSearchTool` finds them; a found tool calls through and shows as
  /// a
  /// line with its reason.
  @Test
  void theChatFindsAndCallsTheProjectsMcpTools() throws IOException {
    try (var mcp = new FakeMcpServer()) {
      bindHeaderConnection(mcp, "linear");
      model.replies.add(RunAgentServiceTest.mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
      model.replies
          .add(RunAgentServiceTest.mkToolCall("linear_echo", "{\"text\":\"hello\",\"reason\":\"Checking Linear\"}"));
      model.replies.add(new AssistantMessage("Linear works."));

      doSend("Does Linear work?");

      var system = RunAgentServiceTest.systemText(model.prompts.getFirst());
      assertTrue(system.contains("- linear — %s".formatted(mcp.mcpUrl())), system);
      var round1 = RunAgentServiceTest.toolNames(model.prompts.get(0));
      assertTrue(round1.contains("toolSearchTool"), round1.toString());
      assertFalse(round1.stream().anyMatch(n -> n.startsWith("linear_")), round1.toString());
      assertTrue(RunAgentServiceTest.toolNames(model.prompts.get(1)).contains("linear_echo"));
      assertEquals(List.of(new ChatLine.ToolCalled("linear_echo", "Checking Linear")), lines);
      assertTrue(mcp.calls.contains("tools/call:echo"), mcp.calls.toString());
      assertTrue(RunAgentServiceTest.toolResponseData(model.prompts.get(2)).contains("hello"));
    }
  }

  /// A bound connection that is not `ACTIVE` gives no tools; the turn runs without contacting its server.
  @Test
  void anUnauthorizedBoundConnectionIsSkipped() throws IOException {
    try (var mcp = new FakeMcpServer()) {
      var linear = bindHeaderConnection(mcp, "linear");
      mcpConnectionRepository.save(linear.withStatus(ConnectionStatus.REAUTH_REQUIRED));
      model.replies.add(new AssistantMessage("Linear needs reconnecting."));

      assertEquals("Linear needs reconnecting.", doSend("Does Linear work?").text());

      var first = model.prompts.getFirst();
      assertFalse(RunAgentServiceTest.toolNames(first).contains("toolSearchTool"));
      assertFalse(RunAgentServiceTest.systemText(first).contains("## Connected tools"));
      assertTrue(mcp.calls.isEmpty(), mcp.calls.toString());
    }
  }

  /// A key refused mid-turn is a tool error the chat relays, and the turn finishes; the connection is marked.
  @Test
  void aKeyRefusedMidTurnIsAToolError() throws IOException {
    try (var mcp = new FakeMcpServer()) {
      var linear = bindHeaderConnection(mcp, "linear");
      // turn 1 fetches the tool list with the good key
      model.replies.add(new AssistantMessage("Hello."));
      doSend("Hi");
      mcp.token = "revoked";
      var before = model.prompts.size();
      model.replies.add(RunAgentServiceTest.mkToolCall("toolSearchTool", "{\"query\":\"echo text back\"}"));
      model.replies
          .add(RunAgentServiceTest.mkToolCall("linear_echo", "{\"text\":\"hello\",\"reason\":\"Checking Linear\"}"));
      model.replies.add(new AssistantMessage("Linear needs reconnecting."));

      assertEquals("Linear needs reconnecting.", doSend("Does Linear work?").text());

      // the round after the call; the class's compaction adds a summary call after it
      var error = RunAgentServiceTest.toolResponseData(model.prompts.get(before + 2));
      var reconnect = "linear needs reconnecting by an admin at Connections (/projects/%s/connections)"
          .formatted(project.id());
      assertTrue(error.contains(reconnect), error);
      assertEquals(ConnectionStatus.REAUTH_REQUIRED, mcpConnectionRepository.findByIdThrow(linear.id()).status());
    }
  }

  /// An `ACTIVE` header connection on `mcp`, bound to the project.
  private McpConnection bindHeaderConnection(FakeMcpServer mcp, String label) {
    var header = new StaticHeader("Authorization", "Bearer %s".formatted(mcp.token));
    var created = McpConnection.createWithHeader(label, null, mcp.mcpUrl(), header, tenant.id());
    var connection = mcpConnectionRepository.insert(created);
    project = projectRepository.save(project.withMcpConnections(Set.of(connection.id())));
    return connection;
  }

  /// The tool result the model got in `prompt`.
  private static String findToolResult(Prompt prompt) {
    var message = prompt.getInstructions().stream()
        .filter(m -> m.getMessageType() == MessageType.TOOL)
        .map(ToolResponseMessage.class::cast)
        .findFirst()
        .orElseThrow();
    return message.getResponses().getFirst().responseData();
  }

  /// A taken name comes back to the model as a tool error, and the turn goes on.
  @Test
  void aTakenNameIsAToolError() {
    agentRepository.insert(Agent.create(project.id(), "Demo"));
    var other = agentRepository.insert(Agent.create(project.id(), "Other"));
    var args = "{\"id\":\"%s\",\"name\":\"demo\",\"reason\":\"Renaming Other\"}".formatted(other.id());
    model.replies.add(RunAgentServiceTest.mkToolCall("updateAgent", args));
    model.replies.add(new AssistantMessage("That name is taken."));

    var replied = doSend("Rename Other to demo");

    assertEquals("That name is taken.", replied.text());
    var result = findToolResult(model.prompts.getLast());
    assertTrue(result.contains("Name already in use"), result);
  }

  /// A send of another turn while one runs on the project is refused, and the running turn's id is the one a reloaded
  /// page follows; the project is free once the turn ends.
  @Test
  void aSecondTurnWhileOneRunsIsRefused() throws InterruptedException {
    var held = UUID.randomUUID();
    model.holding.set(null);
    model.replies.add(ScriptedChatModel.HOLD);
    var auth = SecurityContextHolder.getContext().getAuthentication();
    var stream = Thread.ofVirtual().start(() -> {
      AuthUtils.setNewAuthFromEmpty(auth);
      assertThrows(InterruptedException.class, () -> chat.streamTurn(project.id(), held, "Hold on", List.of(), _ -> {
      }));
    });
    assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (model.holding.get() == null)
        Thread.sleep(25);
    });

    var refused = doStream(UUID.randomUUID(), "Me too", List.of());

    assertEquals(List.of(new ChatLine.Failed("A chat turn is already running on this project")), refused);
    assertEquals(held, chat.findRunningTurnId(project.id()));
    // the interrupt ends the held model call and its turn; the held stream ends with its own interrupt
    var turn = model.holding.get();
    turn.interrupt();
    turn.join(Duration.ofSeconds(10));
    stream.interrupt();
    stream.join(Duration.ofSeconds(10));
    assertNull(chat.findRunningTurnId(project.id()));
    model.replies.add(new AssistantMessage("Back."));
    assertEquals("Back.", doSend("Again").text());
  }

  /// A stopped turn ends its stream with `Stopped`; the history keeps its message, and the project is free again.
  @Test
  void aStoppedTurnEndsWithStopped() throws InterruptedException {
    model.holding.set(null);
    model.replies.add(ScriptedChatModel.HOLD);
    var stopper = Thread.ofVirtual().start(() -> {
      while (model.holding.get() == null)
        Thread.onSpinWait();
      chat.stop(project.id());
    });

    var lines = doStream(UUID.randomUUID(), "Hold on", List.of());

    assertEquals(List.of(new ChatLine.Stopped()), lines);
    stopper.join(Duration.ofSeconds(10));
    model.holding.get().join(Duration.ofSeconds(10));
    assertNull(chat.findRunningTurnId(project.id()));
    assertEquals(List.of(mkSent("Hold on")), mkTimeless(chat.history(project.id())));
    model.replies.add(new AssistantMessage("Back."));
    assertEquals("Back.", doSend("Again").text());
  }

  /// A stream whose client goes at the first line leaves the turn running; a reconnect of the same turn id gets that
  /// line and the reply, a later one the reply alone, and the message runs once with its file claimed once.
  @Test
  void aReconnectPicksUpTheTurn() {
    model.replies.add(RunAgentServiceTest.mkToolCall("listRuns", "{\"reason\":\"Reading the runs\"}"));
    model.replies.add(new AssistantMessage("No runs yet."));
    var turnId = UUID.randomUUID();
    var files = List.of(storeFile("spec.md", "text/markdown", "# Spec".getBytes(StandardCharsets.UTF_8)));
    var auth = SecurityContextHolder.getContext().getAuthentication();

    assertThrows(IllegalStateException.class, () -> assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      AuthUtils.setNewAuthFromEmpty(auth);
      chat.streamTurn(project.id(), turnId, "How are the runs going?", files, _ -> {
        throw new IllegalStateException("client gone");
      });
    }));
    var reconnect = doStream(turnId, "How are the runs going?", files);
    var late = doStream(turnId, "How are the runs going?", files);

    var tool = new ChatLine.ToolCalled("listRuns", "Reading the runs");
    var reply = mkReplied("No runs yet.");
    assertEquals(List.of(tool, reply), mkTimeless(reconnect));
    assertEquals(List.of(reply), mkTimeless(late));
    var sent = mkSent("How are the runs going?", "spec.md");
    assertEquals(List.of(sent, tool, reply), mkTimeless(chat.history(project.id())));
  }

  /// Files sent with a message reach the model as named store media parts on it, text ones as `text/plain`, with a note
  /// naming them under the sender's; their uploads are claimed for the chat, and the history shows the text as typed
  /// with the names.
  @Test
  void filesRideTheirMessageAsMedia() {
    var spec = storeFile("spec.md", "text/markdown", "# Spec".getBytes(StandardCharsets.UTF_8));
    var dot = storeFile("dot.png", "image/png", RunAgentServiceTest.mkPng());
    model.replies.add(new AssistantMessage("Read both."));

    var emitted = doStream(UUID.randomUUID(), "Read these", List.of(spec, dot));

    assertEquals("Read both.", assertInstanceOf(ChatLine.Replied.class, emitted.getLast()).text());
    var user = model.prompts.getFirst().getUserMessage();
    var note = "[From: owner user]\n\nRead these\n\n[Attached: spec.md (id %s), dot.png (id %s)]"
        .formatted(spec.uploadId(), dot.uploadId());
    assertEquals(note, user.getText());
    var media = user.getMedia();
    assertEquals(List.of("text/plain", "image/png"), media.stream().map(m -> m.getMimeType().toString()).toList());
    assertEquals(List.of(spec.uploadId().toString(), dot.uploadId().toString()),
        media.stream().map(Media::getId).toList());
    assertTrue(media.getFirst().getData().toString().startsWith("mem://"), media.getFirst().getData().toString());
    var owner = new Assistant(project.id());
    assertEquals(owner, uploadRepository.findByIdThrow(spec.uploadId()).owner());
    assertEquals(owner, uploadRepository.findByIdThrow(dot.uploadId()).owner());
    assertEquals(mkSent("Read these", "spec.md", "dot.png"), mkTimeless(chat.history(project.id())).getFirst());
  }

  /// More than ten files, a type the model cannot read, or a message over the token cap ends the turn before the
  /// model, and claims nothing.
  @Test
  void aMessageOverTheCapsIsRefused() {
    var note = storeFile("note.txt", "text/plain", "hi".getBytes(StandardCharsets.UTF_8));
    var eleven = Collections.nCopies(11, note);
    var docx = storeFile("brief.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "not really a docx".getBytes(StandardCharsets.UTF_8));
    var big = storeFile("big.txt", "text/plain", "x".repeat(400_000).getBytes(StandardCharsets.UTF_8));

    var tooMany = doStream(UUID.randomUUID(), "Read", eleven);
    var unreadable = doStream(UUID.randomUUID(), "Read", List.of(docx));
    var tooLarge = doStream(UUID.randomUUID(), "Read", List.of(big));

    assertEquals(List.of(new ChatLine.Failed("Send at most 10 files with one message")), tooMany);
    assertEquals(List.of(new ChatLine.Failed("The chat cannot read brief.docx (%s)"
        .formatted("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))), unreadable);
    assertEquals(List.of(new ChatLine.Failed("This message is too large: about 100001 tokens, at most 100000")),
        tooLarge);
    assertTrue(model.prompts.isEmpty());
    assertNull(uploadRepository.findByIdThrow(note.uploadId()).owner());
    assertNull(uploadRepository.findByIdThrow(big.uploadId()).owner());
  }

  /// `bytes` stored as an upload named `name`, as the attachment a send carries.
  private Attachment storeFile(String name, String contentType, byte[] bytes) {
    var upload = uploadService.store("u", new ByteArrayResource(bytes), contentType, bytes.length);
    return new Attachment(upload.id(), name);
  }

  /// A failed model call ends the turn with the owner-facing message, not the model's error.
  @Test
  void aModelFailureEndsTheTurnWithAPlainMessage() {
    model.failures.set(1);

    var emitted = doStream(UUID.randomUUID(), "Build it", List.of());

    assertEquals(List.of(new ChatLine.Failed("The chat could not finish its answer. Please try again.")), emitted);
  }

  /// A malformed tool call ends the turn with the same plain message, not an empty reply.
  @Test
  void aMalformedCallEndsTheTurnWithAPlainMessage() {
    model.replies.add(ScriptedChatModel.MALFORMED);

    var emitted = doStream(UUID.randomUUID(), "Build it", List.of());

    assertEquals(List.of(new ChatLine.Failed("The chat could not finish its answer. Please try again.")), emitted);
  }

  /// A user who is not a member of the project can neither send nor read its chat.
  @Test
  void onlyMembersChat() {
    setUserAuth(mkUser(tenant, "op"), Role.MEMBER);

    assertEquals(List.of(new ChatLine.Failed("You do not have access to this chat")),
        doStream(UUID.randomUUID(), "Hi", List.of()));
    assertThrows(AccessDeniedException.class, () -> chat.history(project.id()));
    assertTrue(model.prompts.isEmpty());
  }

  /// A member's turn has the run tools but no build tools, the prompt names them as a member, and the history shows
  /// each message under its own sender.
  @Test
  void aMemberChatsWithoutTheBuildTools() {
    model.replies.add(new AssistantMessage("Hello."));
    doSend("Hi");
    var member = mkUser(tenant, "op");
    projectService.updateMembers(project.id(), Set.of(owner.id(), member.id()));
    setUserAuth(member, Role.MEMBER);
    model.replies.add(new AssistantMessage("Ask an owner."));
    var before = model.prompts.size();

    doSend("Rename the project");

    var prompt = model.prompts.get(before);
    var tools = RunAgentServiceTest.toolNames(prompt);
    assertTrue(tools.contains("listRuns"), tools.toString());
    assertFalse(tools.contains("updateAgent"), tools.toString());
    assertTrue(RunAgentServiceTest.toolNames(model.prompts.getFirst()).contains("updateAgent"));
    var system = prompt.getSystemMessage().getText();
    assertTrue(system.strip().endsWith("You are talking with op user, a member of this project."), system);
    assertEquals("[From: op user]\n\nRename the project", prompt.getUserMessage().getText());
    var sent = new ChatLine.Sent(new ChatAuthor(member.id(), "op user"), "Rename the project", List.of(),
        Instant.EPOCH);
    assertEquals(List.of(mkSent("Hi"), mkReplied("Hello."), sent, mkReplied("Ask an owner.")),
        mkTimeless(chat.history(project.id())));
  }

  /// Deleting the project deletes its chat's session and releases the files still in it.
  @Test
  void deletingTheProjectDeletesItsChat() {
    var spec = storeFile("spec.md", "text/markdown", "# Spec".getBytes(StandardCharsets.UTF_8));
    doStream(UUID.randomUUID(), "Hi", List.of(spec));
    assertEquals(1, sessionService.findByMetadata(SessionAttributes.PRINCIPAL_NAME, tenant.id().toString()).size());

    projectService.deleteProject(project.id());

    assertEquals(List.of(), sessionService.findByMetadata(SessionAttributes.PRINCIPAL_NAME, tenant.id().toString()));
    assertNull(uploadRepository.findByIdThrow(spec.uploadId()).owner());
  }

  /* Skills */

  /// The Skill tool lists the enabled skills that are on disk and answers with the skill's folder as `skill/<key>`,
  /// the path readText takes; a Pump Up skill missing from its repo is left out.
  @Test
  void skillToolAnnouncesEachSkillAtItsKey(@TempDir Path repoDir) throws IOException {
    var folder = repoDir.resolve("marketing/seo-and-geo-growth-engine");
    Files.createDirectories(folder);
    Files.writeString(folder.resolve("SKILL.md"), "---\nname: seo\ndescription: Grows search traffic\n---\n\nBody.\n");
    doReturn(repoDir).when(gitHubSkills).findRepo(eq("pumpupai"), eq("agentic-company-skills"), any());

    var tools = chat.mkSkillsTool();

    assertEquals(1, tools.length);
    var description = tools[0].getToolDefinition().description();
    assertTrue(description.contains("<name>seo</name>"), description);
    var reply = tools[0].call("{\"command\":\"seo\"}");
    assertTrue(reply.contains("Base directory for this skill: skill/seo-and-geo-growth-engine"), reply);
    assertTrue(reply.contains("Body."), reply);
  }

  /// With no skill on disk there is no Skill tool, since SkillsTool refuses to build empty.
  @Test
  void noSkillsNoSkillTool() {
    assertEquals(0, chat.mkSkillsTool().length);
  }
}
