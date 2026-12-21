package pumpup.core.agent.advisors;

import module java.base;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.SneakyThrows;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.en.EnglishAnalyzer;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.toolsearch.ToolSearchToolCallingAdvisor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.toolsearch.ToolSearchRequest;
import org.springframework.ai.tool.toolsearch.ToolSearchResponse;
import org.springframework.ai.tool.toolsearch.eviction.LruEvictionStrategy;
import org.springframework.ai.tool.toolsearch.index.lucene.LuceneToolIndex;

import pumpup.core.agent.tools.McpResultToolCallback;
import pumpup.core.agent.tools.RunAgentTools;
import pumpup.domain.project.Agent;

/// Upstream tool search over the MCP tools only: our own tools are always declared, and so are the MCP tools the
/// run's agent lists; any other MCP tool once `toolSearchTool` has found it — and from then on for the rest of the
/// session (a run, or a project's chat). One instance, shared by every run and chat.
public class McpToolSearchAdvisor extends ToolSearchToolCallingAdvisor {

  /// Request-context key: this model call's MCP tools, by name.
  static final String MCP_TOOLS_KEY = McpToolSearchAdvisor.class.getName() + ".mcpTools";
  /// Request-context key: this model call's own (non-MCP) tools, always declared.
  static final String OWN_TOOLS_KEY = McpToolSearchAdvisor.class.getName() + ".ownTools";

  /// The stored tool calls of a session's replay.
  private static final EventFilter ACTIVE_CALLS = EventFilter.builder()
      .messageTypes(Set.of(MessageType.ASSISTANT))
      .activeView(true)
      .build();

  private final SessionService sessionService;
  /// Session id → names of the MCP tools found in it, in the order found. Refilled from the transcript after expiry
  /// or restart, so a tool the history calls is still declared.
  private final Cache<String, Set<String>> foundBySession = Caffeine.newBuilder()
      .expireAfterAccess(Duration.ofHours(24))
      .build();

  /// Indexed per session; the system prompts explain the search, so the upstream prompt suffix is off.
  public McpToolSearchAdvisor(ToolCallingManager toolCallingManager, SessionService sessionService) {
    // conversation history off, like the auto-registered advisor with the session memory downstream of it
    super(toolCallingManager, ToolCallingAdvisor.DEFAULT_ORDER, DEFAULT_TOOL_EXECUTION_ELIGIBILITY_CHECKER,
        new NameWordsToolIndex(), "", true, null, false, SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY,
        new LruEvictionStrategy(1000));
    this.sessionService = sessionService;
  }

  /// Index the MCP tools only, and keep both tool sets for [#doBeforeCall]. The loop itself keeps the options it
  /// was called with.
  @Override
  protected ChatClientRequest doInitializeLoop(ChatClientRequest request, CallAdvisorChain chain) {
    var options = (ToolCallingChatOptions) Objects.requireNonNull(request.prompt().getOptions());
    var split = Objects.requireNonNull(options.getToolCallbacks()).stream()
        .collect(Collectors.partitioningBy(t -> t instanceof McpResultToolCallback));
    // partitioningBy always holds both keys
    var mcp = split.get(true);
    var own = split.get(false);
    var mcpOptions = ((ToolCallingChatOptions.Builder<?>) options.mutate()).toolCallbacks(mcp).build();
    var mcpPrompt = request.prompt().mutate().chatOptions(mcpOptions).build();
    var initialized = super.doInitializeLoop(request.mutate().prompt(mcpPrompt).build(), chain);
    var byName = mcp.stream().collect(Collectors.toMap(t -> t.getToolDefinition().name(), t -> t));
    initialized.context().put(MCP_TOOLS_KEY, byName);
    initialized.context().put(OWN_TOOLS_KEY, own);
    return initialized;
  }

  /// Declare our own tools, `toolSearchTool`, the MCP tools the run's agent lists, and every MCP tool found so far in
  /// the session.
  @Override
  @SuppressWarnings("unchecked")
  protected ChatClientRequest doBeforeCall(ChatClientRequest request, CallAdvisorChain chain) {
    var prepared = super.doBeforeCall(request, chain);
    var options = (ToolCallingChatOptions) Objects.requireNonNull(prepared.prompt().getOptions());
    var mcpTools = (Map<String, ToolCallback>) request.context().get(MCP_TOOLS_KEY);
    var own = (List<ToolCallback>) request.context().get(OWN_TOOLS_KEY);
    var sessionId = request.context().get(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY).toString();
    // upstream alone keeps a found tool for one round: it reads the search result from the round's messages, and
    // the loop passes on only the latest tool result (the rest of the history comes from the session memory,
    // further down the chain)
    var found = foundBySession.get(sessionId, this::loadCalledTools);
    // the run's agent, from its tool context; the assistant has none
    var toolContext = Objects.requireNonNull(options.getToolContext());
    var planned = switch (toolContext.get(RunAgentTools.CTX_AGENT)) {
      case Agent agent -> agent.mcpTools();
      case null, default -> List.<String> of();
    };
    // super's list: `toolSearchTool` and the MCP tools the latest search named
    var offered = Objects.requireNonNull(options.getToolCallbacks());
    offered.stream().filter(McpResultToolCallback.class::isInstance)
        .forEach(t -> found.add(t.getToolDefinition().name()));
    // found or planned in an earlier call but no longer offered (unbound, or its provider down): skipped
    var foundTools = found.stream().flatMap(name -> Stream.ofNullable(mcpTools.get(name)));
    var plannedTools = planned.stream().flatMap(name -> Stream.ofNullable(mcpTools.get(name)));
    // the same list every round, so Gemini's prompt cache only misses in the round after a new tool is found; found
    // before planned, as the run's next turn plans this turn's found tools again, in another order
    var declared = Stream.of(own.stream(), foundTools, plannedTools, offered.stream())
        .flatMap(Function.identity())
        .collect(Collectors.toMap(t -> t.getToolDefinition().name(), t -> t, (a, _) -> a, LinkedHashMap::new));
    var options1 = ((ToolCallingChatOptions.Builder<?>) options.mutate())
        .toolCallbacks(new ArrayList<>(declared.values()))
        .build();
    var prompt1 = prepared.prompt().mutate().chatOptions(options1).build();
    return prepared.mutate().prompt(prompt1).build();
  }

  /// The names of the tools the session's active transcript has called, in call order.
  private Set<String> loadCalledTools(String sessionId) {
    // own tools too: only names present in the call's MCP tools are declared
    return sessionService.getEvents(sessionId, ACTIVE_CALLS).stream()
        .flatMap(e -> e.getMessage() instanceof AssistantMessage m ? m.getToolCalls().stream() : Stream.empty())
        .map(AssistantMessage.ToolCall::name)
        .collect(Collectors.toCollection(LinkedHashSet::new));
  }

  /// Upstream's index over each tool name's words and description, text and query split and stemmed alike:
  /// `StandardAnalyzer` alone keeps `plain_getThreads` one token, and `thread` would not match `threads`.
  static final class NameWordsToolIndex extends LuceneToolIndex {

    static final float MIN_SCORE = 0.25f; // upstream's default
    /// A lower-to-upper step inside a camelCase name.
    private static final Pattern CAMEL_STEP = Pattern.compile("([a-z0-9])([A-Z])");
    /// A run of `_`, `-` or `.` between words.
    private static final Pattern SEPARATORS = Pattern.compile("[_\\-.]+");
    /// English analysis (Porter stems, stop words) ahead of upstream's `StandardAnalyzer`, which cannot be swapped.
    private static final Analyzer ENGLISH = new EnglishAnalyzer();

    NameWordsToolIndex() {
      super(0f);
    }

    @Override
    public void add(String sessionId, String id, String toolName, String toolDescription) {
      var words = splitWords("%s. %s".formatted(toolName, toolDescription));
      var text = stemWords(words);
      super.add(sessionId, id, toolName, text);
    }

    /// A tool name or a query as words: `plain_getThreads` becomes `plain get Threads`.
    private static String splitWords(String text) {
      var spaced = CAMEL_STEP.matcher(text).replaceAll("$1 $2");
      return SEPARATORS.matcher(spaced).replaceAll(" ");
    }

    /// Text as its English stems, space-separated: `get Thread Details` becomes `get thread detail`.
    @SneakyThrows
    private static String stemWords(String text) {
      try (var tokens = ENGLISH.tokenStream("", text)) {
        var term = tokens.addAttribute(CharTermAttribute.class);
        var stems = new StringJoiner(" ");
        tokens.reset();
        while (tokens.incrementToken()) {
          stems.add(term.toString());
        }
        tokens.end();
        return stems.toString();
      }
    }

    /// Upstream's search on the split, stemmed query; a query that only matches weakly returns those matches,
    /// not nothing.
    @Override
    public ToolSearchResponse search(ToolSearchRequest request) {
      // unsplit, `getThreads` is one word and matches no word of `plain_getThreads`
      var words = splitWords(request.query());
      var query = stemWords(words);
      var request1 = new ToolSearchRequest(request.sessionId(), query, request.maxResults(),
          request.categoryFilter());
      var all = super.search(request1);
      var strong = all.toolReferences().stream()
          .filter(r -> r.relevanceScore() instanceof Double score && score >= MIN_SCORE)
          .toList();
      // a word in every tool name (the label) scores near 0 on all of them
      var kept = strong.isEmpty() ? all.toolReferences() : strong;
      return new ToolSearchResponse(kept, kept.size(), all.searchMetadata());
    }
  }
}
