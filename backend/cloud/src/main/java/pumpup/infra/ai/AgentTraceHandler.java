package pumpup.infra.ai;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolCallPart;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.tool.observation.ToolCallingObservationContext;
import org.springframework.ai.util.JsonHelper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import pumpup.domain.integration.McpConnection;
import pumpup.external.AnalyticsService;
import pumpup.infra.ai.Turns.AgentTurn;
import pumpup.infra.ai.Turns.ChatTurn;
import pumpup.infra.ai.Turns.Turn;

import static pumpup.infra.ai.Turns.TURN;

/// Agent and assistant turns in PostHog LLM analytics: one `$ai_generation` per model call and one `$ai_span` per tool
/// call, taken from Spring AI's own observations and grouped under the turn's trace.
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentTraceHandler implements ObservationHandler<Observation.Context>, TurnTracer {

  private static final String START_NANOS = "pumpup.start";
  private static final JsonHelper JSON = new JsonHelper();
  /// The Python SDK's per-event limit (`MAX_MSG_SIZE`).
  private static final int MAX_EVENT_BYTES = 900 * 1024;
  /// The prompt size past which a generation can near [#MAX_EVENT_BYTES].
  private static final int LARGE_PROMPT_TOKENS = 150_000;

  private final AnalyticsService analytics;

  /// The properties every event of the turn carries, placed directly under the trace.
  static Map<String, Object> mkProps(Turn turn) {
    return switch (turn) {
      // the session is the run
      case AgentTurn t -> {
        var props = mkTraceProps(t, t.runId().toString());
        props.put("run_id", t.runId().toString());
        props.put("agent_id", t.agentId().toString());
        props.put("project_id", t.projectId().toString());
        props.put("agent", t.agent());
        props.put("step", t.step());
        props.put("turn", t.turn());
        yield props;
      }
      // the session is the project
      case ChatTurn t -> {
        var props = mkTraceProps(t, t.projectId().toString());
        props.put("project_id", t.projectId().toString());
        props.put("project", t.project());
        yield props;
      }
    };
  }

  /// The trace and session ids every event of a turn carries, whatever the turn.
  private static Map<String, Object> mkTraceProps(Turn turn, String sessionId) {
    // PostHog counts root children by parent == trace id; the viewer orders by timestamp - latency, and PostHog's
    // clock-skew correction (sent_at) shifts each batch by its network delay, enough to reorder a generation
    // against the tool span before it — our clock is NTP-synced, so keep the timestamps as captured
    var props = new HashMap<String, Object>();
    props.put("$ai_trace_id", turn.traceId());
    props.put("$ai_parent_id", turn.traceId());
    props.put("$ignore_sent_at", true);
    props.put("$ai_session_id", sessionId);
    props.put("$ai_span_id", UUID.randomUUID().toString());
    props.put("tenant_id", turn.tenantId().toString());
    return props;
  }

  /// Only the agent's model and tool observations — those inside a bound turn.
  @Override
  public boolean supportsContext(Observation.Context context) {
    return TURN.isBound()
        && (context instanceof ChatModelObservationContext || context instanceof ToolCallingObservationContext);
  }

  @Override
  public void onStart(Observation.Context context) {
    context.put(START_NANOS, System.nanoTime());
  }

  /// Captures the finished observation as its PostHog event, attributed to the turn's tenant.
  @Override
  public void onStop(Observation.Context context) {
    var turn = TURN.get();
    var latency = (System.nanoTime() - context.<Long> getRequired(START_NANOS)) / 1e9;
    switch (context) {
      case ChatModelObservationContext chat -> {
        var props = mkGeneration(chat, turn, latency);
        // PostHog rejects an event over ~1 MB and the Java SDK then drops its whole batch; skip only this one, as the
        // Python SDK does. Only a long prompt gets near the limit, so only that one is measured
        var bytes = props.get("$ai_input_tokens") instanceof Integer tokens && tokens > LARGE_PROMPT_TOKENS
            ? JSON.toJson(props).getBytes(StandardCharsets.UTF_8).length
            : 0;
        switch (bytes > MAX_EVENT_BYTES) {
          case true -> log.warn("posthog generation too large, not sent trace={} bytes={}", turn.traceId(), bytes);
          case false -> capture("$ai_generation", turn, props);
        }
      }
      case ToolCallingObservationContext tool -> {
        var props = mkSpan(tool, turn, latency);
        capture("$ai_span", turn, props);
        var name = tool.getToolDefinition().name();
        log.info("agent tool trace={} tool={} ms={}", turn.traceId(), name, Math.round(latency * 1000));
        findMcpConnection(turn, name).ifPresent(mcpConnection -> {
          var mcpProps = mkMcpToolCall(mcpConnection, name, turn);
          capture("mcp:tool_call", turn, mcpProps);
        });
      }
      default -> throw new IllegalStateException("unsupported observation %s".formatted(context.getName()));
    }
  }

  /// One turn event: a run has no person behind it, so the tenant; a chat turn, the person who sent it.
  private void capture(String event, Turn turn, Map<String, Object> props) {
    switch (turn) {
      case AgentTurn _ -> analytics.captureForTenant(event, turn.tenantId(), props);
      case ChatTurn chat -> analytics.captureForUser(event, turn.tenantId(), chat.userId(), props);
    }
  }

  /// The MCP connection a tool came from; empty for our own tools.
  static Optional<McpConnection> findMcpConnection(Turn turn, String name) {
    // MCP tools are `<label>_<tool>`; labels can prefix each other (`linear`, `linear_2`), so the longest wins
    return turn.mcpConnections().stream()
        .filter(c -> name.startsWith("%s_".formatted(c.label())))
        .max(Comparator.comparingInt(c -> c.label().length()));
  }

  /// The product event for a call to a connected MCP server: which service and tool, never the payload.
  static Map<String, Object> mkMcpToolCall(McpConnection mcpConnection, String name, Turn turn) {
    // the model sees `<label>_<tool>`; the event keeps the tool's own name
    var tool = name.substring(mcpConnection.label().length() + 1);
    var provider = Objects.requireNonNullElse(mcpConnection.provider(), "custom");
    var props = new HashMap<String, Object>(Map.of(
        "provider", provider,
        "connection_id", mcpConnection.id().toString(),
        "tool", tool,
        "project_id", turn.projectId().toString()));
    switch (turn) {
      case AgentTurn t -> props.putAll(Map.of(
          "run_id", t.runId().toString(),
          "agent_id", t.agentId().toString(),
          "agent", t.agent()));
      // a chat turn has no run or agent
      case ChatTurn _ -> {
      }
    }
    return props;
  }

  /// Names the turn's trace in PostHog and closes it with its total latency and the model's final status text.
  @Override
  public void captureTurn(Turn turn, long ms, ChatResponse chat) {
    var text = Optional.ofNullable(chat.getResult()).map(g -> g.getOutput().getText()).orElse("");
    log.debug("agent turn trace={} text={}", turn.traceId(), StringUtils.truncate(text, 500));
    // the root is the trace itself: its own id is the trace id and it has no parent
    var props = mkProps(turn);
    props.put("$ai_span_id", turn.traceId());
    props.remove("$ai_parent_id");
    // the trace's name in PostHog's trace list
    var name = switch (turn) {
      case AgentTurn t -> "%s · turn %d".formatted(t.agent(), t.turn());
      case ChatTurn t -> "%s · chat".formatted(t.project());
    };
    props.put("$ai_span_name", name);
    props.put("$ai_latency", ms / 1000.0);
    props.put("$ai_output_state", text);
    capture("$ai_trace", turn, props);
  }

  /// The model call as a `$ai_generation`: model, tokens, the full exchange, and the error if the call failed.
  static Map<String, Object> mkGeneration(ChatModelObservationContext context, Turn turn, double latency) {
    var props = mkProps(turn);
    var request = context.getRequest();
    var options = Objects.requireNonNull(request.getOptions(), "chat options");
    var model = Objects.requireNonNull(options.getModel(), "chat model");
    props.put("$ai_model", model);
    props.put("$ai_provider", context.getOperationMetadata().provider());
    props.put("$ai_latency", latency);
    var input = request.getInstructions().stream().flatMap(AgentTraceHandler::mkMessages).toList();
    props.put("$ai_input", input);
    // a failed call has no response: tokens are required by PostHog, so they read 0 and the error is attached
    switch (context.getResponse()) {
      case ChatResponse response -> {
        var usage = response.getMetadata().getUsage();
        props.put("$ai_input_tokens", usage.getPromptTokens());
        // Gemini's completion count leaves out thinking; output from the total keeps it, as billing does, and PostHog
        // prices output only, reading reasoning as the part of it that is thinking
        var output = usage.getTotalTokens() - usage.getPromptTokens();
        props.put("$ai_output_tokens", output);
        props.put("$ai_reasoning_tokens", output - usage.getCompletionTokens());
        if (usage.getCacheReadInputTokens() instanceof Long cached)
          props.put("$ai_cache_read_input_tokens", cached);
        var outputs = response.getResults().stream().map(Generation::getOutput).toList();
        var choice = mkChoice(outputs);
        props.put("$ai_output_choices", List.of(choice));
      }
      case null -> {
        props.put("$ai_input_tokens", 0);
        props.put("$ai_output_tokens", 0);
      }
    }
    if (context.getError() instanceof Throwable error) {
      props.put("$ai_is_error", true);
      props.put("$ai_error", String.valueOf(error.getMessage()));
    }
    return props;
  }

  /// The tool call as a `$ai_span`: the tool's name, arguments and result under the turn's trace.
  static Map<String, Object> mkSpan(ToolCallingObservationContext context, Turn turn, double latency) {
    var props = mkProps(turn);
    props.put("$ai_span_name", context.getToolDefinition().name());
    props.put("$ai_latency", latency);
    var arguments = mkState(context.getToolCallArguments());
    props.put("$ai_input_state", arguments);
    // a tool failure is text in the result (toolExecutionExceptionProcessor), never an observation error
    var result = mkState(String.valueOf(context.getToolCallResult()));
    props.put("$ai_output_state", result);
    return props;
  }

  /// A tool payload as a span state renders readably: JSON as its value, prose as its lines.
  private static Object mkState(String text) {
    Object value = text;
    // results are JSON (a community tool's prose arrives JSON-quoted), failures plain text; a bad parse must not throw
    // in the tool loop
    if (!text.isEmpty() && "{[\"".indexOf(text.charAt(0)) >= 0) {
      try {
        value = Objects.requireNonNullElse(JSON.fromJson(text, Object.class), text);
      } catch (IllegalStateException e) {
        // prose that happens to open like JSON
      }
    }
    // prose (Bash, ListDirectory) as lines: PostHog's viewer JSON-encodes a string, so a text block reads as one line
    return switch (value) {
      case String prose -> prose.lines().toList();
      default -> value;
    };
  }

  /// One message in PostHog's normalised (OpenAI-style) shape — a TOOL message becomes one `tool` entry per result.
  private static Stream<Map<String, Object>> mkMessages(Message message) {
    var role = message.getMessageType().getValue();
    return switch (message) {
      case AssistantMessage assistant -> {
        var parts = mkParts(assistant);
        yield Stream.of(Map.of("role", role, "content", parts));
      }
      case ToolResponseMessage tool -> tool.getResponses().stream().map(r -> {
        // a community tool's prose arrives JSON-quoted and PostHog shows a string as is, so unquote it; other JSON
        // goes as sent — PostHog's message rules take a string only, an array is split into one message per element
        var data = r.responseData();
        var content = data.startsWith("\"") ? JSON.fromJson(data, String.class) : data;
        return Map.of("role", role, "tool_call_id", r.id(), "name", r.name(), "content", content);
      });
      default -> {
        var text = Objects.requireNonNullElse(message.getText(), "");
        yield Stream.of(Map.of("role", role, "content", text));
      }
    };
  }

  /// The reply as one assistant choice — a Gemini reply is one generation, so this is its one message.
  private static Map<String, Object> mkChoice(List<AssistantMessage> outputs) {
    var parts = outputs.stream().map(AgentTraceHandler::mkParts).flatMap(List::stream).toList();
    return Map.of("role", "assistant", "content", parts);
  }

  /// An assistant message's parts in PostHog's shape and the model's order: thinking, text and function parts.
  private static List<Map<String, Object>> mkParts(AssistantMessage assistant) {
    var parts = new ArrayList<Map<String, Object>>();
    for (var part : assistant.getParts())
      switch (part) {
        // a thought summary; a signature-only part has no text
        case ReasoningPart(String text, _, _, _) when StringUtils.hasLength(text) ->
          parts.add(Map.of("type", "thinking", "thinking", text));
        case TextPart(String text, _, _) when !text.isEmpty() -> parts.add(Map.of("type", "text", "text", text));
        case ToolCallPart(ToolCall call, _, _) -> {
          // the arguments go as the model's JSON string: PostHog parses that itself
          var function = Map.of("name", call.name(), "arguments", call.arguments());
          parts.add(Map.of("type", "function", "id", call.id(), "function", function));
        }
        // media and provider-only parts have no PostHog shape
        default -> {
        }
      }
    return parts;
  }
}
