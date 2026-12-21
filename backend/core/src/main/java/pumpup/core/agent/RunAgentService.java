package pumpup.core.agent;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import gg.jte.generated.precompiled.Templates;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springaicommunity.agent.common.workspace.Workspace;
import org.springaicommunity.agent.tools.BraveWebSearchTool;
import org.springaicommunity.agent.tools.FileSystemTools;
import org.springaicommunity.agent.tools.GlobTool;
import org.springaicommunity.agent.tools.GrepTool;
import org.springaicommunity.agent.tools.ListDirectoryTool;
import org.springaicommunity.agent.tools.ShellTools;
import org.springaicommunity.agent.tools.SmartWebFetchTool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.PromptUserSpec;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.content.Media;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import pumpup.infra.ai.TurnTracer;
import pumpup.infra.ai.Turns;
import pumpup.infra.ai.Turns.AgentTurn;
import pumpup.core.agent.advisors.McpToolSearchAdvisor;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.sandbox.SandboxExecFactory;
import pumpup.infra.ai.AiModelProvider;
import pumpup.core.agent.tools.AgentToolProvider;
import pumpup.core.agent.tools.JqTool;
import pumpup.core.agent.tools.McpResultToolCallback;
import pumpup.core.agent.tools.ReadUrlTool;
import pumpup.core.agent.tools.RunAgentTools;
import pumpup.core.agent.tools.RunAgentTools.CallState;
import pumpup.core.agent.tools.SecretScrubber;
import pumpup.core.agent.tools.WorkspaceWrappedToolCallback;
import pumpup.core.hitl.HitlQueryService;
import pumpup.core.hitl.RunAgent;
import pumpup.core.hitl.RunAgent.Retry;
import pumpup.domain.data.TableRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.AgentSummary;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.run.Event;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.project.ContextService;
import pumpup.domain.data.FormRepository;
import pumpup.core.billing.BillingOperations;
import pumpup.core.billing.BillingOperations.TurnUsage;
import pumpup.core.integration.McpConnectionToolsService;
import pumpup.core.integration.SecretService;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin.FormOrigin;
import pumpup.infra.ai.MongoSessionRepository;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.config.properties.AgentProps;

/// The Spring AI agent behind [RunAgent]: one `ChatClient` turn on the run's session (id = run id), with
/// the tool loop framework-owned. Tools record domain events, whose publish drives the loop's next wake.
@Slf4j
@Service
@RequiredArgsConstructor
public class RunAgentService implements RunAgent {

  /// Advisor-context key carrying the turn's `AtomicBoolean`, set when a tool-call limit is breached.
  public static final String CTX_LIMIT_HIT = "pumpup_limit_hit";
  /// The first words of every turn prompt (`turn.jte`), which mark where a turn starts in the transcript.
  public static final String TURN_PROMPT_HEAD = "Current time: ";
  /// Metadata key of a turn's opening message: the [AgentCursor] for the turn after it.
  static final String CURSOR = "cursor";
  /// Continuations per turn (`readAttachment` reads and refused gates) — a cost bound: each replays the transcript
  /// plus every attached file.
  static final int MAX_CONTINUATIONS = 10;
  /// The time zone of the current time in the turn prompt — hardcoded: users have no real zone yet.
  static final ZoneId AGENT_ZONE = ZoneId.of("America/Los_Angeles");

  @Lazy
  @Qualifier("runAgentClient")
  private final ChatClient chatClient;
  private final Templates templates;
  private final HitlQueryService hitlQueryService;
  private final RunAgentTools tools;
  private final RunWorkspaceService workspaceService;
  private final SmartWebFetchTool webFetch;
  private final ObjectProvider<BraveWebSearchTool> webSearch;
  private final ReadUrlTool readUrl;
  private final List<AgentToolProvider> extraToolProviders;
  private final SandboxExecFactory sandboxExecFactory;
  private final AgentProps props;
  private final MongoSessionRepository sessionRepository;
  private final ObjectMapper objectMapper;
  private final TurnTracer turnTracer;
  private final BillingOperations billingService;
  private final AiModelProvider aiModelProvider;
  private final McpConnectionToolsService mcpConnectionToolsService;
  private final ProjectRepository projectRepository;
  private final AgentRepository agentRepository;
  private final TableRepository tableRepository;
  private final AgentService agentService;
  private final FormRepository formRepository;
  private final SecretService secretService;
  private final Clock clock;
  // not @Lazy: the advisor finds itself in the chain by identity, which a lazy proxy breaks
  private final McpToolSearchAdvisor toolSearch;

  /// Per-run turn state, stored on each turn's opening message: the last event the model was shown, the next turn
  /// number, and the agent and project versions last shown.
  record AgentCursor(@Nullable ObjectId lastEventSeen, int turn, int agentVersion, int projectVersion) {
  }

  /// One agent turn for the run: build the prompts, run the model calls with their tools, then record usage. The
  /// opening message carries the next cursor. Exceptions propagate to the loop's retry unchanged; a retry says so.
  @Override
  public TurnResult turn(Agent agent, Run run, @Nullable Retry retry) {
    var state = loadTurnState(agent, run);
    var project = state.project();
    var workspace = state.workspace();
    var cursor = state.cursor();
    var delta = loadEventDelta(run, cursor.lastEventSeen());
    var mcpTools = mcpConnectionToolsService.loadTools(project, false);
    var secrets = loadSecrets(project);
    var system = renderSystemText(state, mcpTools.mcpConnections(), secrets);
    var user = renderUserText(state, delta, retry);
    var nextCursor = mkNextCursor(state, delta);
    var contextEnv = ContextService.mkEnv(project, agent);
    var workspaceTools = mkWorkspaceTools(run, workspace.root(), workspace.scratch(), contextEnv, secrets);
    var geminiSafeTools = aiModelProvider.wrapTools(mcpTools.callbacks());
    // the MCP tools this turn calls, by name
    var called = ConcurrentHashMap.<String> newKeySet();
    var mcpCallbacks = McpResultToolCallback.mkWrappedTools(workspace.root(), called, geminiSafeTools);

    var start = System.nanoTime();
    // one trace per turn: the tracer sees every model and tool observation inside
    var agentTurn = new AgentTurn(AuthUtils.currentTenantId(), run.id(), agent.id(), project.id(), agent.name(),
        state.step().id(), cursor.turn(), mcpTools.mcpConnections());
    // per turn, not per call: a continuation restarts the framework's count but not the turn
    var limitHit = new AtomicBoolean();
    var calls = ScopedValue.where(Turns.TURN, agentTurn)
        .call(() -> callModel(project, agent, run, workspace.root(), limitHit, system, user, nextCursor,
            workspaceTools, mcpCallbacks));
    var chat = calls.getLast();
    var ms = (System.nanoTime() - start) / 1_000_000;
    // the agent's next run declares the turn's called tools from its first call
    agentService.addNewMcpTools(agent, called);
    reportTurn(run, agentTurn, calls, ms);
    // the reply's text parts; its thought summaries are reasoning parts, outside getText()
    var status = Optional.ofNullable(chat.getResult()).map(g -> g.getOutput().getText()).orElse("");
    return new TurnResult(status, limitHit.get());
  }

  /// What one turn loaded at its start: the run's step, the project, the cursor and the prepared workspace.
  private record TurnState(Project project, Agent agent, Run run, Step step, AgentCursor cursor,
      RunWorkspaceService.Workspace workspace) {
  }

  /// The run's state for a turn; a fresh cursor on the run's first turn.
  private TurnState loadTurnState(Agent agent, Run run) {
    var step = agent.currentStepOf(run);
    // read once per turn: a project edit during a turn applies from the next one
    var project = projectRepository.findByIdThrow(agent.projectId());
    var cursor = loadCursor(agent, project, run);
    var workspace = workspaceService.prepare(project, agent, run);
    return new TurnState(project, agent, run, step, cursor, workspace);
  }

  /// The cursor on the run's newest opening message; a fresh one before its first turn.
  private AgentCursor loadCursor(Agent agent, Project project, Run run) {
    return sessionRepository.findLastMetadata(run.id().toString(), CURSOR)
        .map(doc -> objectMapper.convertValue(doc, AgentCursor.class))
        .orElseGet(() -> new AgentCursor(null, 0, agent.version(), project.version()));
  }

  /// The run's events after `since`, at most `recentEvents`.
  ///
  /// @param complete false when more events follow
  private record EventDelta(List<Event> events, boolean complete) {
  }

  /// The run's events after `since` (all of them when null), capped at `recentEvents`.
  private EventDelta loadEventDelta(Run run, @Nullable ObjectId since) {
    // one past the cap: the extra event is what tells a delta that fills the cap from one that has more after it
    var page = hitlQueryService.findRunEvents(run.id(), since, props.recentEvents() + 1);
    var complete = page.size() <= props.recentEvents();
    var events = complete ? page : page.subList(0, props.recentEvents());
    return new EventDelta(events, complete);
  }

  /// The env vars a turn's sandbox gets: the Slack connection's token, then the org secrets.
  private Map<String, String> loadSecrets(Project project) {
    // read once per turn: a secret added or rotated during a run applies from the next turn
    // [tmp slack] the Slack connection's token first, so an org secret of the same name replaces it
    // (pumpupai/monorepo#250)
    var secrets = new HashMap<String, String>();
    mcpConnectionToolsService.findSlackToken(project)
        .ifPresent(t -> secrets.put(McpConnectionToolsService.SLACK_TOKEN, t));
    secrets.putAll(secretService.loadEnv());
    return secrets;
  }

  /// The turn's system prompt, never persisted by the session.
  private String renderSystemText(TurnState state, List<McpConnection> mcpConnections, Map<String, String> secrets) {
    var project = state.project();
    var agent = state.agent();
    // sorted, so the prompt text is the same on every turn
    var secretNames = secrets.keySet().stream().sorted().toList();
    // the agents startRuns can name; sorted, so the prompt text is the same on every turn
    var otherAgents = agentRepository.findSummariesByProjectId(project.id()).stream()
        .filter(p -> !p.id().equals(agent.id())).map(AgentSummary::name).sorted().toList();
    var tables = tableRepository.findByProjectIdOrderByIdAsc(project.id());
    // project + agent + other agent names + tables + workspace root + MCP connections + secret names
    return templates
        .promptsAgentSystem(project, agent, otherAgents, tables, state.workspace().root(), mcpConnections, secretNames)
        .render();
  }

  /// The turn's opening user message: the run snapshot, scratch pad, workspace listing and event delta, from the
  /// current time, ending with a note when it retries the turn after a failed attempt.
  private String renderUserText(TurnState state, EventDelta delta, @Nullable Retry retry) {
    var run = state.run();
    var cursor = state.cursor();
    var now = ZonedDateTime.now(clock.withZone(AGENT_ZONE));
    var definitionEdited = cursor.agentVersion() != state.agent().version()
        || cursor.projectVersion() != state.project().version();
    var firstTurn = cursor.lastEventSeen() == null;
    // turn.jte prints the start form on the first turn only, so later turns skip the read
    var form = switch (run.origin()) {
      case FormOrigin(var formId, _) when firstTurn -> formRepository.findById(formId).orElse(null);
      default -> null;
    };
    return templates
        .promptsAgentTurn(now, run, state.step(), delta.events(), firstTurn, delta.complete(), definitionEdited,
            state.workspace(), form, state.project().scratchPad(), retry)
        .render();
  }

  /// The cursor past this turn's events, as the map the turn's opening message carries.
  private Map<?, ?> mkNextCursor(TurnState state, EventDelta delta) {
    var events = delta.events();
    var last = events.isEmpty() ? state.cursor().lastEventSeen() : events.getLast().id();
    var next = new AgentCursor(last, state.cursor().turn() + 1, state.agent().version(), state.project().version());
    return objectMapper.convertValue(next, Map.class);
  }

  /// Report a finished turn: the log line, the analytics trace, and the usage event that bills its tokens.
  private void reportTurn(Run run, AgentTurn agentTurn, List<ChatResponse> calls, long ms) {
    var chat = calls.getLast();
    var model = chat.getMetadata().getModel();
    var usage = calls.stream().map(c -> c.getMetadata().getUsage()).toList();
    var promptTokens = usage.stream().mapToLong(Usage::getPromptTokens).sum();
    var completionTokens = usage.stream().mapToLong(Usage::getCompletionTokens).sum();
    var totalTokens = usage.stream().mapToLong(Usage::getTotalTokens).sum();
    log.info("agent turn run={} model={} ms={} calls={} tokens prompt={} completion={} total={}", agentTurn.runId(),
        model, ms, calls.size(), promptTokens, completionTokens, totalTokens);
    turnTracer.captureTurn(agentTurn, ms, chat);
    var cachedTokens = usage.stream().map(Usage::getCacheReadInputTokens).filter(Objects::nonNull)
        .mapToLong(Long::longValue).sum();
    // output from the total: Gemini bills thinking as output, and only the total keeps it through tool rounds
    var turnUsage = new TurnUsage(promptTokens - cachedTokens, cachedTokens, totalTokens - promptTokens);
    billingService.recordTurn(run, agentTurn.turn(), model, turnUsage);
  }

  /// The turn's model calls in order: the opening call plus one continuation per returnDirect round that did not
  /// park the run, capped.
  private List<ChatResponse> callModel(Project project, Agent agent, Run run, Path root, AtomicBoolean limitHit,
      String system, String user, Map<?, ?> nextCursor, ToolCallback[] workspaceTools,
      ToolCallback[] mcpCallbacks) {
    var calls = new ArrayList<ChatResponse>();
    var media = List.<Media> of();
    var toolNames = "";
    ChatResponse chat;
    CallState state;
    // one call = one framework tool loop, normally the whole turn; a returnDirect round (readAttachment or a gate)
    // ends it before the call runs. A read's files ride the next call's user message (the model is re-called with
    // the media attached, capped per turn), a refused gate's error is answered the same way; only a parked run (a
    // gate opened, or a wait for runs) ends the turn.
    do {
      state = new CallState();
      var toolContext = Map.<String, Object> of(
          RunAgentTools.CTX_RUN_ID, run.id(),
          RunAgentTools.CTX_AGENT, agent,
          RunAgentTools.CTX_PROJECT, project,
          RunAgentTools.CTX_ROOT, root.toAbsolutePath().normalize(),
          RunAgentTools.CTX_CALL_STATE, state);
      var userSpec = mkUserSpec(calls.size(), user, nextCursor, media, toolNames);
      chat = callModelOnce(run, limitHit, system, workspaceTools, mcpCallbacks, toolContext, userSpec);
      calls.add(chat);
      media = state.attachmentMedia;
      toolNames = mkToolNames(chat);
    } while (isReturnDirect(chat) && !state.parked && calls.size() <= MAX_CONTINUATIONS + 1);
    return calls;
  }

  /// The distinct tools of a returnDirect round, named in the next continuation; empty for a text finish.
  private static String mkToolNames(ChatResponse chat) {
    return chat.getResults().stream()
        .map(g -> g.getMetadata().<String> get(ToolExecutionResult.METADATA_TOOL_NAME))
        .filter(Objects::nonNull)
        .distinct().collect(Collectors.joining(", "));
  }

  /// Call 0 sends the turn prompt with the cursor; call n the continuation — the media the previous call's read
  /// queued (read n), or the failure of the `tools` it called, so the model always sees the outcome of its round.
  private static Consumer<PromptUserSpec> mkUserSpec(int index, String opening, Map<?, ?> nextCursor,
      List<Media> media, String tools) {
    // no media = the read or gate call failed and the model must see why, and past the cap the files are withheld
    // with a notice, so the transcript never ends on an unkept promise
    var names = media.stream().map(Media::getName).collect(Collectors.joining(", "));
    return switch (index) {
      case 0 -> u -> u.text(opening).metadata(Map.of(CURSOR, nextCursor));
      case int n when media.isEmpty() -> u -> u.text("%s failed (%d) — see its result.".formatted(tools, n));
      case int n when n > MAX_CONTINUATIONS -> u -> u.text(
          "readAttachment cap reached (%d per turn): %s not attached — continue with what you have.".formatted(
              MAX_CONTINUATIONS, names));
      case int n -> u -> u.text("Attached %d file(s), read %d: %s".formatted(media.size(), n, names))
          .media(media.toArray(Media[]::new));
    };
  }

  /// One model call = one framework tool loop; the opening prompt and each continuation differ only in `user`.
  /// MCP tools sit behind `toolSearchTool`; without any, the default tool loop runs.
  private ChatResponse callModelOnce(Run run, AtomicBoolean limitHit, String system,
      ToolCallback[] workspaceTools, ToolCallback[] mcpCallbacks, Map<String, Object> toolContext,
      Consumer<PromptUserSpec> user) {
    var allTools = new ArrayList<Object>(List.of(tools, webFetch, readUrl, workspaceTools, mcpCallbacks));
    webSearch.ifAvailable(allTools::add);
    extraToolProviders.forEach(p -> allTools.addAll(p.tools()));
    var response = chatClient.prompt()
        .system(system)
        .user(user)
        .tools(allTools.toArray())
        .toolContext(toolContext)
        .advisors(a -> {
          a.param(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY, run.id().toString())
              .param(SessionMemoryAdvisor.SESSION_METADATA_CONTEXT_KEY,
                  Map.of(SessionAttributes.PRINCIPAL_NAME, AuthUtils.currentTenantId().toString()))
              .param(CTX_LIMIT_HIT, limitHit);
          // a ToolAdvisor on the request replaces the auto-registered tool loop
          if (mcpCallbacks.length > 0)
            a.advisors(toolSearch);
        })
        .call()
        .chatClientResponse();
    return Objects.requireNonNull(response.chatResponse(), "agent turn returned no chat response");
  }

  /// The per-turn tool set over the run's workspace; `scratch` is the sandbox's `/tmp`, `contextEnv` (the project's
  /// and
  /// the agent's env values) and `secrets` its extra env.
  private ToolCallback[] mkWorkspaceTools(Run run, Path root, Path scratch, Map<String, String> contextEnv,
      Map<String, String> secrets) {
    // filesystem tools, confined to the root by the library (symlink-aware; an omitted search path = the root)
    var ws = Workspace.local(root);
    var fs = FileSystemTools.builder().workspace(ws).build();
    var grep = GrepTool.builder().workspace(ws).build();
    var glob = GlobTool.builder().workspace(ws).build();
    var ls = ListDirectoryTool.builder().workspace(ws).build();
    var jq = new JqTool(root);
    // Bash on the one-shot sandbox — only the sync callback, so BashOutput / KillShell are never registered
    var owner = AuthUtils.getPrincipal();
    // a secret wins over a project or agent env value of the same name
    var env = new HashMap<>(contextEnv);
    env.putAll(secrets);
    var backend = sandboxExecFactory.mkBackend(run.id(), run.agentId(), run.projectId(), owner, root, scratch, env);
    var shell = ShellTools.builder().execBackend(backend).build();
    var bash = Arrays.stream(ToolCallbacks.from(shell))
        .filter(t -> t.getToolDefinition().name().equals("Bash")).findFirst().orElseThrow();
    // one wrapper over all of them: the input-dir write rule, the Bash description and the secret scrub
    var delegates = ToolCallbacks.from(fs, grep, glob, ls, jq);
    var all = Stream.concat(Arrays.stream(delegates), Stream.of(bash)).toArray(ToolCallback[]::new);
    var scrubber = SecretScrubber.mkScrubber(secrets);
    return WorkspaceWrappedToolCallback.mkWrappedTools(root, scrubber, all);
  }

  /// The call ended on a returnDirect round (gate or `readAttachment`) rather than a text reply.
  private static boolean isReturnDirect(ChatResponse chat) {
    return chat.getResults().stream()
        .anyMatch(g -> ToolExecutionResult.FINISH_REASON.equals(g.getMetadata().getFinishReason()));
  }
}
