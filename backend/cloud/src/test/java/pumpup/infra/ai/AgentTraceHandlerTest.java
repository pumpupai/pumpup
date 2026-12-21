package pumpup.infra.ai;

import module java.base;

import io.micrometer.observation.Observation;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.messages.part.MessagePart;
import org.springframework.ai.chat.messages.part.ReasoningPart;
import org.springframework.ai.chat.messages.part.TextPart;
import org.springframework.ai.chat.messages.part.ToolCallPart;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.tool.observation.ToolCallingObservationContext;

import pumpup.infra.ai.Turns.AgentTurn;
import pumpup.infra.ai.Turns.ChatTurn;
import pumpup.domain.integration.McpConnection;
import pumpup.external.AnalyticsService;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/// The PostHog events built off Spring AI's observations: a generation carries the run keys, model, tokens and the
/// exchange with tool calls and results; a tool span carries its name, arguments and result under the same trace.
class AgentTraceHandlerTest {

  final ObjectId tenant = new ObjectId();
  final ObjectId runId = new ObjectId();
  final ObjectId agentId = new ObjectId();
  final ObjectId projectId = new ObjectId();
  final AgentTurn turn = new AgentTurn(tenant, runId, agentId, projectId, "Expense Approval", "triage", 2, List.of());

  @Test
  void generationCarriesRunKeysAndTheFullExchange() {
    var options = ToolCallingChatOptions.builder().model("gemini").build();
    var call = new ToolCall("c1", "function", "addNote", "{\"message\":\"hi\"}");
    var assistant = AssistantMessage.builder().content("").toolCalls(List.of(call)).build();
    var tool = ToolResponseMessage.builder().responses(List.of(new ToolResponse("c1", "addNote", "\"abc\""))).build();
    var messages = List.<Message> of(new SystemMessage("sys"), new UserMessage("go"), assistant, tool);
    var context = ChatModelObservationContext.builder().prompt(new Prompt(messages, options)).provider("test").build();
    var metadata = ChatResponseMetadata.builder().model("gemini-x").usage(new DefaultUsage(10, 5, 18)).build();
    context.setResponse(new ChatResponse(List.of(new Generation(new AssistantMessage("Noted."))), metadata));

    var props = AgentTraceHandler.mkGeneration(context, turn, 1.5);

    assertEquals(runId + "-2", props.get("$ai_trace_id"));
    assertEquals(runId + "-2", props.get("$ai_parent_id"));
    assertEquals(runId.toString(), props.get("$ai_session_id"));
    assertEquals(tenant.toString(), props.get("tenant_id"));
    assertEquals(agentId.toString(), props.get("agent_id"));
    assertEquals(projectId.toString(), props.get("project_id"));
    assertEquals("Expense Approval", props.get("agent"));
    assertEquals("triage", props.get("step"));
    assertEquals(2, props.get("turn"));
    assertEquals(true, props.get("$ignore_sent_at"));
    assertEquals("gemini", props.get("$ai_model"));
    assertEquals("test", props.get("$ai_provider"));
    assertEquals(10, props.get("$ai_input_tokens"));
    assertEquals(8, props.get("$ai_output_tokens"));
    assertEquals(3, props.get("$ai_reasoning_tokens"));
    assertEquals(1.5, props.get("$ai_latency"));
    assertFalse(props.containsKey("$ai_is_error"));
    var input = (List<?>) props.get("$ai_input");
    assertEquals(List.of("system", "user", "assistant", "tool"),
        input.stream().map(e -> ((Map<?, ?>) e).get("role")).toList());
    // a tool result is a string — prose unquoted, JSON as sent
    var function = Map.of("name", "addNote", "arguments", "{\"message\":\"hi\"}");
    var parts = List.of(Map.of("type", "function", "id", "c1", "function", function));
    assertEquals(Map.of("role", "assistant", "content", parts), input.get(2));
    var result = Map.of("role", "tool", "tool_call_id", "c1", "name", "addNote", "content", "abc");
    assertEquals(result, input.get(3));
    var answer = List.of(Map.of("type", "text", "text", "Noted."));
    assertEquals(List.of(Map.of("role", "assistant", "content", answer)), props.get("$ai_output_choices"));
  }

  /// PostHog splits an array content into one message per element, so a JSON result stays the string Spring AI sent
  /// and prose keeps its newlines.
  @Test
  void toolResultsInTheExchangeStayStrings() {
    var options = ToolCallingChatOptions.builder().model("gemini").build();
    var events = new ToolResponse("c1", "listRunEvents", "[{\"id\":1},{\"id\":2}]");
    var listing = new ToolResponse("c2", "ListDirectory", "\"line one\\nline two\"");
    var tool = ToolResponseMessage.builder().responses(List.of(events, listing)).build();
    var context = ChatModelObservationContext.builder().prompt(new Prompt(List.of(tool), options)).provider("test")
        .build();

    var props = AgentTraceHandler.mkGeneration(context, turn, 1.0);

    var input = (List<?>) props.get("$ai_input");
    assertEquals("[{\"id\":1},{\"id\":2}]", ((Map<?, ?>) input.get(0)).get("content"));
    assertEquals("line one\nline two", ((Map<?, ?>) input.get(1)).get("content"));
  }

  /// One Gemini reply's parts in order: thinking, text, then the tool call, all in the one choice.
  @Test
  void aReplysPartsAreTheOneChoiceInOrder() {
    var options = ToolCallingChatOptions.builder().model("gemini").build();
    var context = ChatModelObservationContext.builder().prompt(new Prompt("hi", options)).provider("test").build();
    var call = new ToolCall("c1", "function", "Bash", "{\"command\":\"ls\"}");
    List<MessagePart> parts = List.of(new ReasoningPart("Let me see.", null, null, Map.of()), TextPart.of("Noted."),
        new ToolCallPart(call, null, Map.of()));
    var reply = AssistantMessage.builder().parts(parts).build();
    context.setResponse(new ChatResponse(List.of(new Generation(reply))));

    var props = AgentTraceHandler.mkGeneration(context, turn, 1.0);

    var function = Map.of("name", "Bash", "arguments", "{\"command\":\"ls\"}");
    var expected = List.of(Map.of("type", "thinking", "thinking", "Let me see."),
        Map.of("type", "text", "text", "Noted."),
        Map.of("type", "function", "id", "c1", "function", function));
    assertEquals(List.of(Map.of("role", "assistant", "content", expected)), props.get("$ai_output_choices"));
  }

  /// A call that threw has no response: zero tokens, the error attached.
  @Test
  void failedGenerationCarriesTheError() {
    var options = ToolCallingChatOptions.builder().model("gemini").build();
    var context = ChatModelObservationContext.builder().prompt(new Prompt("hi", options)).provider("test").build();
    context.setError(new IllegalStateException("boom"));

    var props = AgentTraceHandler.mkGeneration(context, turn, 0.1);

    assertEquals(0, props.get("$ai_input_tokens"));
    assertEquals(true, props.get("$ai_is_error"));
    assertEquals("boom", props.get("$ai_error"));
    assertFalse(props.containsKey("$ai_output_choices"));
  }

  @Test
  void toolSpanCarriesNameArgumentsAndResult() {
    var definition = DefaultToolDefinition.builder().name("addNote").description("d").inputSchema("{}").build();
    var context = ToolCallingObservationContext.builder().toolDefinition(definition)
        .toolMetadata(ToolMetadata.builder().build()).toolCallArguments("{\"message\":\"hi\"}").build();
    context.setToolCallResult("\"line one\\nline two\"");

    var props = AgentTraceHandler.mkSpan(context, turn, 0.04);

    assertEquals(runId + "-2", props.get("$ai_trace_id"));
    assertEquals("addNote", props.get("$ai_span_name"));
    assertEquals(Map.of("message", "hi"), props.get("$ai_input_state"));
    assertEquals(List.of("line one", "line two"), props.get("$ai_output_state"), "JSON-quoted prose, as lines");
    assertEquals(0.04, props.get("$ai_latency"));
  }

  /// Prose from a community tool, and text that fails to parse as JSON, go up as lines.
  @Test
  void toolSpanKeepsNonJsonPayloadsAsText() {
    var definition = DefaultToolDefinition.builder().name("ListDirectory").description("d").inputSchema("{}").build();
    var context = ToolCallingObservationContext.builder().toolDefinition(definition)
        .toolMetadata(ToolMetadata.builder().build()).toolCallArguments("{not json").build();
    context.setToolCallResult("total 2\nfoo.txt");

    var props = AgentTraceHandler.mkSpan(context, turn, 0.01);

    assertEquals(List.of("{not json"), props.get("$ai_input_state"));
    assertEquals(List.of("total 2", "foo.txt"), props.get("$ai_output_state"));
  }

  /// The root event names the trace and is the trace itself: its span id is the trace id and it has no parent.
  @Test
  void traceEventNamesTheTurn() {
    var analytics = mock(AnalyticsService.class);
    List<MessagePart> parts = List.of(new ReasoningPart("Let me see.", null, null, Map.of()), TextPart.of("Noted."));
    var chat = new ChatResponse(List.of(new Generation(AssistantMessage.builder().parts(parts).build())));
    new AgentTraceHandler(analytics).captureTurn(turn, 4700, chat);
    ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.captor();
    verify(analytics).captureForTenant(eq("$ai_trace"), eq(tenant), captor.capture());
    var props = captor.getValue();

    assertEquals("Expense Approval · turn 2", props.get("$ai_span_name"));
    assertEquals(runId + "-2", props.get("$ai_trace_id"));
    assertEquals(runId + "-2", props.get("$ai_span_id"));
    assertFalse(props.containsKey("$ai_parent_id"));
    assertEquals(4.7, props.get("$ai_latency"));
    assertEquals("Noted.", props.get("$ai_output_state"));
    assertEquals("triage", props.get("step"));
  }

  /// A chat turn is one trace in the project's session, captured against the owner, with no run keys.
  @Test
  void chatTurnIsTracedInTheProjectsSessionAgainstTheOwner() {
    var analytics = mock(AnalyticsService.class);
    var owner = new ObjectId();
    var chatTurn = new ChatTurn(tenant, owner, projectId, "Ops", "t1", List.of());
    new AgentTraceHandler(analytics).captureTurn(chatTurn, 1200, new ChatResponse(List.of()));
    ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.captor();
    verify(analytics).captureForUser(eq("$ai_trace"), eq(tenant), eq(owner), captor.capture());
    var props = captor.getValue();

    assertEquals("Ops · chat", props.get("$ai_span_name"));
    assertEquals("t1", props.get("$ai_trace_id"));
    assertEquals(projectId.toString(), props.get("$ai_session_id"));
    assertEquals(projectId.toString(), props.get("project_id"));
    assertFalse(props.containsKey("run_id"));
    verifyNoMoreInteractions(analytics);
  }

  /// A chat turn's MCP tool call is a `mcp:tool_call` for the owner, with the tool's own name and no run keys.
  @Test
  void chatMcpToolCallIsCapturedForTheOwnerWithoutRunKeys() {
    var analytics = mock(AnalyticsService.class);
    var owner = new ObjectId();
    var linear = McpConnection.createWithOAuth("linear", "linear", "https://mcp.linear.app/mcp", owner)
        .withId(new ObjectId());
    var chatTurn = new ChatTurn(tenant, owner, projectId, "Ops", "t1", List.of(linear));
    var definition = DefaultToolDefinition.builder().name("linear_list_issues").description("d").inputSchema("{}")
        .build();
    var context = ToolCallingObservationContext.builder().toolDefinition(definition)
        .toolMetadata(ToolMetadata.builder().build()).toolCallArguments("{}").build();
    var handler = new AgentTraceHandler(analytics);
    ScopedValue.where(Turns.TURN, chatTurn).run(() -> {
      handler.onStart(context);
      handler.onStop(context);
    });
    ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.captor();
    verify(analytics).captureForUser(eq("mcp:tool_call"), eq(tenant), eq(owner), captor.capture());

    assertEquals(Map.of("provider", "linear", "connection_id", linear.id().toString(), "tool", "list_issues",
        "project_id", projectId.toString()), captor.getValue());
  }

  /// An event over PostHog's size limit is not sent, so it cannot take the rest of its batch down with it.
  @Test
  void anOversizedGenerationIsNotSent() {
    var analytics = mock(AnalyticsService.class);
    var options = ToolCallingChatOptions.builder().model("gemini").build();
    var prompt = new Prompt("x".repeat(1024 * 1024), options);
    var context = ChatModelObservationContext.builder().prompt(prompt).provider("test").build();
    var metadata = ChatResponseMetadata.builder().usage(new DefaultUsage(260_000, 5, 260_010)).build();
    context.setResponse(new ChatResponse(List.of(new Generation(new AssistantMessage("Noted."))), metadata));
    var handler = new AgentTraceHandler(analytics);
    ScopedValue.where(Turns.TURN, turn).run(() -> {
      handler.onStart(context);
      handler.onStop(context);
    });

    verifyNoInteractions(analytics);
  }

  /// Outside a turn (the scratch client) the handler stays out of the way.
  @Test
  void observationsOutsideATurnAreNotSupported() {
    var handler = new AgentTraceHandler(null);
    var context = ChatModelObservationContext.builder().prompt(new Prompt("hi")).provider("test").build();

    assertFalse(handler.supportsContext(context));
    var inTurn = ScopedValue.where(Turns.TURN, turn).call(() -> handler.supportsContext(context));
    assertTrue(inTurn);
    assertFalse(handler.supportsContext(new Observation.Context()));
  }
}
