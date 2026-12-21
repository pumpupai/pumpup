package pumpup.core.assistant;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import gg.jte.generated.precompiled.Templates;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.workspace.Workspace;
import org.springaicommunity.agent.tools.BraveWebSearchTool;
import org.springaicommunity.agent.tools.SkillsTool;
import org.springaicommunity.agent.tools.SmartWebFetchTool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.content.Media;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Service;
import org.springframework.util.MimeType;
import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionEvent;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.session.tool.SessionRecallTools;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.augment.AugmentedToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.core.NestedExceptionUtils;
import tools.jackson.databind.json.JsonMapper;
import com.pumpup.jrpc.api.RpcUnion;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.ai.TurnTracer;
import pumpup.infra.ai.Turns;
import pumpup.infra.ai.AttachmentTokenTrigger;
import pumpup.core.agent.advisors.McpToolSearchAdvisor;
import pumpup.core.agent.tools.AgentToolProvider;
import pumpup.core.agent.tools.ReadUrlTool;
import pumpup.core.integration.McpConnectionToolsService;
import pumpup.core.integration.McpConnectionToolsService.McpTools;
import pumpup.core.integration.SecretService;
import pumpup.core.skill.SkillService;
import pumpup.core.summary.SummaryService;
import pumpup.core.upload.ContentTypes;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.common.Types;
import pumpup.domain.data.TableService;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.data.FormRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.integration.Secret;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.external.AnalyticsService;
import pumpup.infra.ai.AiModelProvider;
import pumpup.infra.blob.ObjectStore;
import pumpup.infra.config.properties.AssistantProps;
import pumpup.infra.auth.ProjectAccess;
import pumpup.common.Utils;
import pumpup.infra.ai.Turns.ChatTurn;
import pumpup.infra.ai.MongoSessionRepository;
import pumpup.core.agent.tools.McpResultToolCallback;
import pumpup.external.AppEvents.AssistantChanged;
import pumpup.infra.auth.AuthUtils;

/// The assistant: the members' way to operate and review the project and the owners' way to build and change it, one
/// session per project shared by them all, and one turn at a time per project.
@Slf4j
@Service
public class AssistantService {

  /// The most files on one message.
  static final int MAX_FILES = 10;
  /// The most estimated tokens of one message, text and files; well under `compact-at-tokens`, so a few large
  /// messages fit before a compaction.
  static final int MAX_MESSAGE_TOKENS = 100_000;
  /// Gemini's tokens for a PDF page, at the default media resolution.
  static final int PDF_PAGE_TOKENS = 560;
  /// Gemini's tokens for an image, at the default media resolution.
  static final int IMAGE_TOKENS = 1_120;

  /// The user messages and replies of a session, compacted ones included.
  private static final EventFilter HISTORY = EventFilter.builder()
      .messageTypes(Set.of(MessageType.USER, MessageType.ASSISTANT))
      .excludeSynthetic(true)
      .build();
  private static final JsonMapper JSON = JsonMapper.shared();

  private final ChatClient chatClient;
  private final SessionService sessionService;
  private final ProjectAccess projectAccess;
  private final ProjectRepository projectRepository;
  private final UserRepository userRepository;
  private final TurnTracer turnTracer;
  private final McpToolSearchAdvisor toolSearch;
  private final AnalyticsService analytics;
  private final ApplicationEventPublisher publisher;
  /// `conversation_search` over the chat's own session, compacted messages included.
  private final SessionRecallTools recallTools;

  private final ProjectBuildTools buildTools;
  private final ProjectRunTools runTools;
  private final TextTools textTools;
  private final AgentRepository agentRepository;
  private final FormRepository formRepository;
  private final TableService tableService;
  private final McpConnectionRepository mcpConnectionRepository;
  private final McpConnectionToolsService mcpConnectionToolsService;
  private final SecretService secretService;
  private final Templates templates;
  private final SmartWebFetchTool webFetch;
  private final ObjectProvider<BraveWebSearchTool> webSearch;
  private final ReadUrlTool readUrl;
  private final List<AgentToolProvider> extraToolProviders;
  private final AssistantProps props;
  private final ProjectService projectService;
  private final UploadRepository uploadRepository;
  private final ObjectStore objectStore;
  private final AiModelProvider aiModelProvider;
  private final SummaryService summaryService;
  private final SkillService skillService;

  /// The last turn of each project, running or ended: the per-project lock (one JVM).
  private final Map<ObjectId, Turn> turns = new ConcurrentHashMap<>();

  public AssistantService(@Lazy @Qualifier("assistantClient") ChatClient chatClient,
      @Qualifier("agentSessionService") SessionService sessionService, ProjectAccess projectAccess,
      ProjectRepository projectRepository, UserRepository userRepository, TurnTracer turnTracer,
      McpToolSearchAdvisor toolSearch,
      ProjectBuildTools buildTools, ProjectRunTools runTools, TextTools textTools, AgentRepository agentRepository,
      FormRepository formRepository, TableService tableService, McpConnectionRepository mcpConnectionRepository,
      McpConnectionToolsService mcpConnectionToolsService,
      SecretService secretService, Templates templates, SmartWebFetchTool webFetch,
      ObjectProvider<BraveWebSearchTool> webSearch, ReadUrlTool readUrl, List<AgentToolProvider> extraToolProviders,
      AssistantProps props, AnalyticsService analytics, ProjectService projectService,
      UploadRepository uploadRepository, ObjectStore objectStore, AiModelProvider aiModelProvider,
      SummaryService summaryService,
      SkillService skillService, ApplicationEventPublisher publisher) {
    this.chatClient = chatClient;
    this.sessionService = sessionService;
    this.projectAccess = projectAccess;
    this.projectRepository = projectRepository;
    this.userRepository = userRepository;
    this.turnTracer = turnTracer;
    this.toolSearch = toolSearch;
    this.analytics = analytics;
    this.publisher = publisher;
    this.recallTools = SessionRecallTools.builder(sessionService).build();
    this.buildTools = buildTools;
    this.runTools = runTools;
    this.textTools = textTools;
    this.agentRepository = agentRepository;
    this.formRepository = formRepository;
    this.tableService = tableService;
    this.mcpConnectionRepository = mcpConnectionRepository;
    this.mcpConnectionToolsService = mcpConnectionToolsService;
    this.secretService = secretService;
    this.templates = templates;
    this.webFetch = webFetch;
    this.webSearch = webSearch;
    this.readUrl = readUrl;
    this.extraToolProviders = extraToolProviders;
    this.props = props;
    this.projectService = projectService;
    this.uploadRepository = uploadRepository;
    this.objectStore = objectStore;
    this.aiModelProvider = aiModelProvider;
    this.summaryService = summaryService;
    this.skillService = skillService;
  }

  /// Who sent an assistant message, as they were named when they sent it.
  public record ChatAuthor(ObjectId userId, String name) {
  }

  /// One line of the chat, in the history and as a turn streams.
  @RpcUnion
  public sealed interface ChatLine {

    /// A person's message.
    ///
    /// @param author Who sent it.
    /// @param text The message as typed.
    /// @param files The names of the files sent with it.
    /// @param at When it was sent.
    record Sent(ChatAuthor author, String text, List<String> files, Instant at) implements ChatLine {
    }

    /// The chat called a tool.
    ///
    /// @param name The tool's name.
    /// @param reason What the call does, in the model's words for the user.
    record ToolCalled(String name, String reason) implements ChatLine {
    }

    /// The chat's answer, which ends a turn.
    ///
    /// @param at When it was given.
    record Replied(String text, Instant at) implements ChatLine {
    }

    /// The turn did not finish, which also ends it; never in the history.
    record Failed(String message) implements ChatLine {
    }

    /// A member stopped the turn, which also ends it; never in the history.
    record Stopped() implements ChatLine {
    }
  }

  /// The argument every chat tool gets on top of its own, sent to the chat instead of to the tool.
  record ToolCallReason(@ToolParam(description = AssistantPrompts.TOOL_CALL_REASON) String reason) {
  }

  /* Turns */

  /// One turn as a stream of the page's `turnId`: a line per tool call, then `Replied`, `Stopped`, or `Failed` for
  /// any refusal or error. A stream of the same id attaches to the turn again; the turn finishes even with no
  /// stream attached.
  public void streamTurn(ObjectId projectId, UUID turnId, String text, List<Attachment> files, Consumer<ChatLine> emit)
      throws InterruptedException {
    // checked before the turns map changes, so only someone with access can replace or follow a turn; a refusal
    // is an end line, as an error would close the stream and the page would reconnect
    switch (projectAccess.isMember(projectId)) {
      case true -> attachTurn(projectId, turnId, text, files, emit);
      case false -> emit.accept(new ChatLine.Failed("You do not have access to this chat"));
    }
  }

  /// The lines of the project's turn of `turnId`, started when the project has none running; `Failed` while
  /// another runs.
  private void attachTurn(ObjectId projectId, UUID turnId, String text, List<Attachment> files,
      Consumer<ChatLine> emit)
      throws InterruptedException {
    // a reconnect finds its turn, so its files are claimed once; a new id replaces the project's last turn once it has
    // ended
    var turn = turns.compute(projectId, (_, old) -> switch (old) {
      case Turn t when t.id().equals(turnId) || t.isRunning() -> t;
      case null, default -> startTurn(projectId, turnId, text, files);
    });
    switch (turn.id().equals(turnId)) {
      case true -> sendLines(turn, emit);
      case false -> emit.accept(new ChatLine.Failed("A chat turn is already running on this project"));
    }
  }

  /// One turn on a project, kept until the project's next turn so a late reconnect gets its end line.
  ///
  /// @param id The page's id for the turn, the same on each reconnect.
  /// @param lines The lines no stream has taken yet, then the end line, which stays.
  /// @param thread The thread the turn runs on.
  /// @param stopped Whether a member stopped it.
  private record Turn(UUID id, LinkedBlockingDeque<ChatLine> lines, Thread thread, AtomicBoolean stopped) {
    boolean isRunning() {
      return thread.isAlive();
    }
  }

  /// A new turn on its own thread with the caller's login, so a disconnect does not stop it.
  private Turn startTurn(ObjectId projectId, UUID turnId, String text, List<Attachment> files) {
    var lines = new LinkedBlockingDeque<ChatLine>();
    var stopped = new AtomicBoolean();
    var body = new DelegatingSecurityContextRunnable(() -> doStreamTurn(projectId, text, files, lines, stopped));
    var thread = Thread.ofVirtual().name("chat-%s".formatted(projectId)).start(body);
    return new Turn(turnId, lines, thread, stopped);
  }

  /// Stop the project's running turn; what it saved before the stop stays. A no-op when none runs.
  public void stop(ObjectId projectId) {
    if (turns.get(projectId) instanceof Turn t && t.isRunning()) {
      // set before the interrupt, so the turn's catch sees it
      t.stopped().set(true);
      t.thread().interrupt();
    }
  }

  /// The turn's lines into `lines`, ending in `Replied`, `Stopped` once `stopped`, or `Failed` for any refusal or
  /// error.
  private void doStreamTurn(ObjectId projectId, String text, List<Attachment> files,
      LinkedBlockingDeque<ChatLine> lines, AtomicBoolean stopped) {
    try {
      var replied = send(projectId, text, files, lines::add);
      lines.add(replied);
    } catch (ValidationException e) {
      // the sender's own input: no stack trace
      log.info("Chat turn refused on project {}: {}", projectId, e.getMessage());
      lines.add(new ChatLine.Failed(e.getMessage()));
    } catch (Exception e) {
      switch (stopped.get()) {
        case true -> {
          log.info("Chat turn stopped on project {}", projectId);
          lines.add(new ChatLine.Stopped());
        }
        case false -> {
          // the stream is already open with a 200, so an error status would not reach the client
          log.warn("Chat turn failed on project {}", projectId, e);
          analytics.capture("errors:chat_turn_failed", Map.of("project_id", projectId.toString(),
              "plan", AuthUtils.getPrincipal().plan(), "cause",
              String.valueOf(Objects.requireNonNullElse(e.getCause(), e))));
          // Vertex refused the request itself (a 4xx other than a rate limit): our bug, so Error Reporting files it
          if (aiModelProvider.isProviderClientError(NestedExceptionUtils.getMostSpecificCause(e)))
            log.error("Provider refused a chat turn on project {}", projectId, e);
          var message = Objects.requireNonNullElse(e.getMessage(), "The chat failed");
          lines.add(new ChatLine.Failed(message));
        }
      }
    } finally {
      // a stopped or failed turn may have saved writes too
      refreshSummaries(projectId);
    }
  }

  /// Bring the Playbook summaries up to date, without holding up the project's next turn.
  private void refreshSummaries(ObjectId projectId) {
    // a thread of its own: a turn counts as running while its thread is alive
    var runnable = new DelegatingSecurityContextRunnable(() -> summaryService.refresh(projectId));
    Thread.ofVirtual().name("summary-%s".formatted(projectId)).start(runnable);
  }

  /// The turn's lines to `emit` up to its end line; a disconnect ends the wait with an interrupt.
  private static void sendLines(Turn turn, Consumer<ChatLine> emit) throws InterruptedException {
    ChatLine line;
    do {
      line = turn.lines().takeFirst();
      try {
        emit.accept(line);
      } catch (RuntimeException e) {
        // the client has gone: the line goes back for its reconnect
        turn.lines().putFirst(line);
        throw e;
      }
    } while (line instanceof ChatLine.ToolCalled);
    // the end line stays, for a reconnect that missed it
    turn.lines().putFirst(line);
  }

  /// Answer `text` and its `files` on the project's chat, sending a line to `sink` per tool call.
  private ChatLine.Replied send(ObjectId projectId, String text, List<Attachment> files,
      Consumer<ChatLine.ToolCalled> sink) {
    // every project has a chat, which the session advisor creates on the first turn
    var project = projectRepository.findByIdThrow(projectId);
    var attached = attachFiles(project, text, files);
    return doTurn(project, text, attached, sink);
  }

  /// The media parts of a message's attachments, and their token estimate.
  private record Attached(List<Media> media, int tokens) {
  }

  /// Claim `files` for the project's chat as store media parts named by their labels; refuses a type the model does
  /// not read, and a message over [#MAX_FILES] or [#MAX_MESSAGE_TOKENS].
  private Attached attachFiles(Project project, String text, List<Attachment> files) {
    if (files.size() > MAX_FILES)
      throw new ValidationException("Send at most %d files with one message".formatted(MAX_FILES));
    var uploads = files.stream().map(f -> uploadRepository.findByIdThrow(f.uploadId())).toList();
    var fileTokens = IntStream.range(0, files.size()).map(i -> mkTokens(files.get(i), uploads.get(i))).sum();
    var tokens = AttachmentTokenTrigger.estimateTextTokens(text.length()) + fileTokens;
    if (tokens > MAX_MESSAGE_TOKENS)
      throw new ValidationException("This message is too large: about %d tokens, at most %d"
          .formatted(tokens, MAX_MESSAGE_TOKENS));
    var ids = files.stream().map(Types.Attachment::uploadId).toList();
    projectService.claimChatFiles(project.id(), ids);
    var media = IntStream.range(0, files.size()).mapToObj(i -> mkMedia(files.get(i), uploads.get(i))).toList();
    return new Attached(media, fileTokens);
  }

  /// Gemini's tokens for `upload` (named `file`), estimated; refuses a type the model does not read.
  private static int mkTokens(Attachment file, Upload upload) {
    return switch (upload.contentType()) {
      case ContentTypes.PDF -> switch (upload.pageCount()) {
        case null -> throw new ValidationException("Could not read the PDF %s".formatted(file.label()));
        case Integer pages -> pages * PDF_PAGE_TOKENS;
      };
      case String ct when ct.startsWith("image/") -> IMAGE_TOKENS;
      case String ct when ContentTypes.isText(ct) -> AttachmentTokenTrigger.estimateTextTokens(upload.size());
      case String ct -> throw new ValidationException("The chat cannot read %s (%s)".formatted(file.label(), ct));
    };
  }

  /// `upload` as a store media part, its id the upload's and its name the file's label.
  private Media mkMedia(Attachment file, Upload upload) {
    // Vertex takes only text/plain of the text types; Gemini reads Markdown, HTML and the rest as plain text anyway
    var mimeType = ContentTypes.isText(upload.contentType()) ? "text/plain" : upload.contentType();
    return objectStore.resolveMedia(upload.objectKey(), mimeType, upload.id().toString(), file.label());
  }

  /// One chat turn, as one analytics trace recorded against the sender.
  private ChatLine.Replied doTurn(Project project, String text, Attached attached,
      Consumer<ChatLine.ToolCalled> sink) {
    var principal = AuthUtils.getPrincipal();
    var userId = principal.userId();
    // named as now, so the message keeps the name even after a rename or a delete
    var user = userRepository.findByIdThrow(userId);
    var sender = new ChatAuthor(userId, user.fullName());
    // the bound MCP connections' tools; an unauthorized one is skipped, and the prompt shows its status
    // before the prompt, so it shows the statuses this load marked
    var mcpTools = mcpConnectionToolsService.loadTools(project, true);
    var turn = new ChatTurn(principal.tenantId(), userId, project.id(), project.name(), Utils.mkV7UUID().toString(),
        mcpTools.mcpConnections());
    var start = System.nanoTime();
    // one trace per turn: the tracer sees every model and tool observation inside
    var response = ScopedValue.where(Turns.TURN, turn)
        .call(() -> callModel(project, sender, text, attached, mcpTools, sink));
    var ms = (System.nanoTime() - start) / 1_000_000;
    turnTracer.captureTurn(turn, ms, response);
    var reply = Optional.ofNullable(response.getResult()).map(g -> g.getOutput().getText()).orElse("");
    return new ChatLine.Replied(reply, Instant.now());
  }

  /// One model call from `sender` with the chat's prompt and tools on its session, which the session advisor creates
  /// on the first turn. MCP tools sit behind `toolSearchTool`.
  private ChatResponse callModel(Project project, ChatAuthor sender, String text, Attached attached,
      McpTools mcpTools, Consumer<ChatLine.ToolCalled> sink) {
    var system = mkSystemPrompt(project, sender);
    var owner = project.owners().contains(sender.userId());
    var tools = mkToolsWithReason(owner, mcpTools.callbacks(), sink);
    // one session per project, keyed by the project id
    var sessionId = project.id().toString();
    var request = chatClient.prompt()
        .system(system)
        // UserNoteAdvisor names the sender and the attachments for the model, past the session
        .user(u -> u.text(text)
            .media(attached.media().toArray(Media[]::new))
            .metadata(Map.of(MongoSessionRepository.ATTACHED_TOKENS, attached.tokens(),
                MongoSessionRepository.AUTHOR_ID, sender.userId().toString(),
                MongoSessionRepository.AUTHOR_NAME, sender.name())))
        .tools((Object[]) tools)
        .toolContext(Map.of(ProjectBuildTools.CTX_PROJECT, project))
        // principal = tenant as for runs
        .advisors(a -> {
          a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, sessionId)
              .param(SessionMemoryAdvisor.SESSION_METADATA_CONTEXT_KEY,
                  Map.of(SessionAttributes.PRINCIPAL_NAME, AuthUtils.currentTenantId().toString()));
          // a ToolAdvisor on the request replaces the auto-registered tool loop
          if (mcpTools.callbacks().length > 0)
            a.advisors(toolSearch);
        });
    // other tabs refetch the history and follow the turn; here, not at turn start, so the session advisor has
    // usually saved the message by the refetch
    publisher.publishEvent(new AssistantChanged(project.id()));
    ChatResponse response;
    try {
      var chatResponse = request.call().chatResponse();
      response = Objects.requireNonNull(chatResponse, "chat turn returned no chat response");
    } catch (RuntimeException e) {
      // a model timeout or error reaches the sender as this text; the cause keeps the detail for the log and analytics
      throw new IllegalStateException("The chat could not finish its answer. Please try again.", e);
    }
    return response;
  }

  /// The chat's system prompt for `sender`, with the docs index, ending in the project as it is now: its agents and
  /// forms and tables, and the org's connections and secrets.
  private String mkSystemPrompt(Project project, ChatAuthor sender) {
    var senderIsOwner = project.owners().contains(sender.userId());
    var agents = agentRepository.findByProjectId(project.id());
    var forms = formRepository.findByProjectIdOrderByIdAsc(project.id());
    var tables = tableService.findTableCounts(project.id());
    var connections = mcpConnectionRepository.findAll();
    var secretNames = secretService.list().stream().map(Secret::name).toList();
    var docsIndex = readUrl.readUrl(props.docsIndexUrl());
    return templates.promptsChatSystem(project, sender.name(), senderIsOwner, agents, forms, tables, connections,
        secretNames, docsIndex).render();
  }

  /// The chat's tools for an `owner` or not, and `mcpCallbacks`, each taking a [ToolCallReason] that goes to `sink`
  /// as a line instead of to the tool.
  private ToolCallback[] mkToolsWithReason(boolean owner, ToolCallback[] mcpCallbacks,
      Consumer<ChatLine.ToolCalled> sink) {
    // session recall too, so its calls show a reason like every other chat tool
    var toolObjects = Stream.concat(mkToolObjects(owner).stream(), Stream.of(recallTools)).toArray();
    var own = mkReasoned(MethodToolCallbackProvider.builder().toolObjects(toolObjects).build(), sink);
    // skills help an owner build, so a member gets none
    var skillTools = owner ? mkSkillsTool() : new ToolCallback[0];
    var skills = mkReasoned(ToolCallbackProvider.from(skillTools), sink);
    // outermost, so tool search tells the MCP tools apart; a large result is cut
    // the chat keeps no tool list, so the called names are dropped
    var reasoned = mkReasoned(ToolCallbackProvider.from(mcpCallbacks), sink);
    var mcp = McpResultToolCallback.mkWrappedTools(null, new HashSet<>(), reasoned);
    return Stream.of(own, skills, mcp).flatMap(Arrays::stream).toArray(ToolCallback[]::new);
  }

  /// The `Skill` tool over the org's enabled skills, each announced at `skill/<key>` for readText; none when the org
  /// has no skill enabled.
  ToolCallback[] mkSkillsTool() {
    var folders = skillService.listSkillFolders();
    // SkillsTool refuses to build with no skills
    if (folders.isEmpty())
      return new ToolCallback[0];
    // a skill's base path is its folder, as given to addSkillsDirectories
    var keys = folders.sequencedEntrySet().stream()
        .collect(Collectors.toMap(e -> e.getValue().toString(), Map.Entry::getKey));
    var workspace = new Workspace() {
      // SkillsTool reads only display
      @Override
      public Path root() {
        return Path.of("skill");
      }

      @Override
      public String display(String hostPath) {
        return "skill/%s".formatted(keys.get(hostPath));
      }
    };
    var dirs = folders.values().stream().map(Path::toString).toList();
    var tool = SkillsTool.builder()
        .addSkillsDirectories(dirs)
        .workspace(workspace)
        .toolDescriptionTemplate(AssistantPrompts.SKILLS)
        .build();
    return new ToolCallback[] { tool };
  }

  /// An owner builds and runs the project; a member runs it, and reads the project from the prompt.
  private List<Object> mkToolObjects(boolean owner) {
    var all = new ArrayList<Object>(switch (owner) {
      case true -> List.of(buildTools, runTools, textTools, webFetch, readUrl);
      case false -> List.of(runTools, webFetch, readUrl);
    });
    webSearch.ifAvailable(all::add);
    extraToolProviders.forEach(p -> all.addAll(p.tools()));
    return all;
  }

  /// `tools`, each with the [ToolCallReason] argument sent to `sink`, made Gemini-safe.
  private ToolCallback[] mkReasoned(ToolCallbackProvider tools, Consumer<ChatLine.ToolCalled> sink) {
    var reasoned = AugmentedToolCallbackProvider.<ToolCallReason> builder()
        .delegate(tools)
        .argumentType(ToolCallReason.class)
        .argumentConsumer(e -> {
          // null only for a `null` tool input; a call's input is always an object
          var args = Objects.requireNonNull(e.arguments());
          var line = new ChatLine.ToolCalled(e.toolDefinition().name(), args.reason());
          sink.accept(line);
        })
        .build();
    // Gemini rejects the `$defs` that nested params (steps, schedule) put in a schema
    return aiModelProvider.wrapTools(reasoned.getToolCallbacks());
  }

  /// The id of the turn running on the project, for a page that reloads mid-turn to follow it; null when idle.
  public @Nullable UUID findRunningTurnId(ObjectId projectId) {
    return switch (turns.get(projectId)) {
      case Turn t when t.isRunning() -> t.id();
      case null, default -> null;
    };
  }

  /* History */

  /// The project's chat so far, oldest first, compacted turns included; member-gated.
  public List<ChatLine> history(ObjectId projectId) {
    projectAccess.requireMember(projectId);
    var events = sessionService.getEvents(projectId.toString(), HISTORY);
    return events.stream().flatMap(AssistantService::mkLines).toList();
  }

  /// The lines a session event shows: a person's message, the tool calls the chat made, or its reply.
  private static Stream<ChatLine> mkLines(SessionEvent event) {
    return switch (event.getMessage()) {
      // text beside tool calls is not a reply, as in a live turn; the stored call keeps the reason the tool never saw
      case AssistantMessage m when m.hasToolCalls() -> m.getToolCalls().stream()
          .map(call -> {
            var reason = JSON.readTree(call.arguments()).path("reason").asString();
            return new ChatLine.ToolCalled(call.name(), reason);
          });
      case AssistantMessage m ->
        Stream.of(new ChatLine.Replied(Objects.requireNonNullElse(m.getText(), ""), event.getTimestamp()));
      case UserMessage m -> Stream.of(mkSent(m, event.getTimestamp()));
      // the HISTORY filter lets only USER and ASSISTANT messages through
      default -> Stream.empty();
    };
  }

  /// A person's message sent `at`, with its author and the names of its attachments.
  private static ChatLine.Sent mkSent(UserMessage message, Instant at) {
    var files = message.getMedia().stream().map(Media::getName).toList();
    var metadata = message.getMetadata();
    var authorId = new ObjectId((String) metadata.get(MongoSessionRepository.AUTHOR_ID));
    // every message a person sends carries both author keys
    var authorName = (String) Objects.requireNonNull(metadata.get(MongoSessionRepository.AUTHOR_NAME));
    var author = new ChatAuthor(authorId, authorName);
    return new ChatLine.Sent(author, Objects.requireNonNullElse(message.getText(), ""), files, at);
  }
}
