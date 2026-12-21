package pumpup.core.agent;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.EventFilter;
import org.springframework.ai.session.EventType;
import org.springframework.ai.session.SessionEvent;
import org.springframework.stereotype.Service;

import pumpup.common.Utils;
import pumpup.infra.ai.MongoSessionRepository;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.tools.ToolResults;
import pumpup.core.agent.tools.RunAgentTools;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ContainerNode;
import tools.jackson.databind.node.ObjectNode;

/// One run's agent transcript from its session, split into turns, for the assistant to review.
@Service
@RequiredArgsConstructor
public class RunTranscriptService {

  /// The run agent's tools that open a human gate.
  private static final Set<String> GATE_TOOLS = Set.of(
      RunAgentTools.REQUEST_APPROVAL, RunAgentTools.REQUEST_ELICITATION);

  /// A tool result up to this long is shown whole.
  static final int TRIM_OVER_CHARS = 1000;
  /// Chars kept from each end of a stubbed Bash result.
  static final int BASH_KEEP_CHARS = 500;
  /// Chars kept from the start of any other stubbed result, and of a stubbed JSON value's first item.
  static final int KEEP_CHARS = 200;
  /// Marks a stub.
  static final String TRIMMED = "trimmed";
  private static final String BASH = "Bash";
  private static final String WEB_FETCH = "WebFetch";
  private static final JsonMapper JSON = JsonMapper.shared();

  /// Every message event a run stored itself, in log order.
  private static final EventFilter ORIGINALS = EventFilter.builder()
      .eventTypes(Set.of(EventType.MESSAGE))
      .excludeSynthetic(true)
      .build();

  private final MongoSessionRepository sessionRepository;

  /// One agent turn: its events in order, each long tool result stubbed.
  ///
  /// @param number 1-based, in the order the turns ran.
  public record Turn(int number, List<SessionEvent> events) {

    public Instant start() {
      return events.getFirst().getTimestamp();
    }

    public Instant end() {
      return events.getLast().getTimestamp();
    }

    /// The tool calls the model made in this turn.
    public long countToolCalls() {
      return streamToolCalls().count();
    }

    /// The turn called `requestApproval` or `requestElicitation`, which may have refused the call.
    public boolean callsGateTool() {
      return streamToolCalls().anyMatch(call -> GATE_TOOLS.contains(call.name()));
    }

    /// Every tool call of the turn's assistant messages.
    private Stream<AssistantMessage.ToolCall> streamToolCalls() {
      return events.stream()
          .map(SessionEvent::getMessage)
          .flatMap(m -> m instanceof AssistantMessage a ? a.getToolCalls().stream() : Stream.empty());
    }
  }

  /// The run's turns in order; empty before its first turn.
  public List<Turn> readTurns(ObjectId runId) {
    // the whole log, compacted turns included; compaction summaries left out
    var events = sessionRepository.findEvents(runId.toString(), ORIGINALS);
    var groups = new ArrayList<List<SessionEvent>>();
    for (var event : events) {
      // readAttachment and failed-gate continuations are USER messages too; only a turn prompt starts a turn
      if (isTurnPrompt(event))
        groups.add(new ArrayList<>());
      groups.getLast().add(mkTrimmedEvent(event));
    }
    return IntStream.range(0, groups.size()).mapToObj(i -> new Turn(i + 1, groups.get(i))).toList();
  }

  /// `event` is a turn's opening prompt, which starts with the head `turn.jte` prints.
  private static boolean isTurnPrompt(SessionEvent event) {
    return event.getMessage() instanceof UserMessage user
        && Objects.requireNonNullElse(user.getText(), "").startsWith(RunAgentService.TURN_PROMPT_HEAD);
  }

  /// `event` with its long tool results stubbed.
  private static SessionEvent mkTrimmedEvent(SessionEvent event) {
    var message = switch (event.getMessage()) {
      case ToolResponseMessage tool -> mkStubbedTool(tool);
      case Message other -> other;
    };
    return SessionEvent.builder()
        .id(event.getId())
        .sessionId(event.getSessionId())
        .timestamp(event.getTimestamp())
        .message(message)
        .metadata(event.getMetadata())
        .build();
  }

  /// `tool` with each long result stubbed.
  private static ToolResponseMessage mkStubbedTool(ToolResponseMessage tool) {
    var responses = tool.getResponses().stream().map(RunTranscriptService::trimToolResult).toList();
    return ToolResponseMessage.builder().responses(responses).metadata(tool.getMetadata()).build();
  }

  /// A long tool result as its stub; others unchanged.
  private static ToolResponse trimToolResult(ToolResponse response) {
    return switch (response) {
      // short results cost little to keep; WebFetch's are already a short summary
      case ToolResponse(_, String name, String data) when data.length() <= TRIM_OVER_CHARS || name.equals(WEB_FETCH) ->
        response;
      case ToolResponse(String id, String name, String data) -> {
        var stub = JSON.writeValueAsString(trimStub(name, data));
        // escaped text only just over the limit can stub larger than it is: keep the original then
        yield Optional.of(stub).filter(s -> s.length() < data.length()).map(s -> new ToolResponse(id, name, s))
            .orElse(response);
      }
    };
  }

  /// The short JSON that replaces a long tool result.
  private static JsonNode trimStub(String name, String data) {
    var json = ToolResults.mkParsed(data);
    var savedPrefix = RunWorkspaceService.RESULTS_DIR + "/";
    return switch (json) {
      // a saved whole result: its preview without the sample record, so it trims like a saved preview
      case ObjectNode saved when saved.path("path").asString("").startsWith(savedPrefix)
          && saved.get("result") instanceof ContainerNode<?> result -> {
        var preview = ToolResults.mkPreview(saved.path("path").asString(), result, KEEP_CHARS);
        ObjectNode node = JSON.valueToTree(preview);
        node.remove("first");
        yield node.put(TRIMMED, true);
      }
      // a saved preview, or a whole text result: drop the result and sample record, keep path/records/keys — the
      // results/ file has the whole result
      case ObjectNode saved when saved.path("path").asString("").startsWith(savedPrefix) -> {
        saved.remove(List.of("first", "result"));
        yield saved.put(TRIMMED, true);
      }
      // any other JSON object or array: record count, keys and a short first item
      case ContainerNode<?> container -> {
        var preview = ToolResults.mkPreview(null, container, KEEP_CHARS);
        ObjectNode node = JSON.valueToTree(preview);
        yield node.put(TRIMMED, true);
      }
      // plain text sent as a JSON string (Bash, Read, Grep)
      case JsonNode text when text.isString() -> mkTextStub(name, text.asString());
      // text that was not valid JSON
      default -> mkTextStub(name, data);
    };
  }

  /// The stub for long text: its length and its start, plus its end for Bash.
  private static ObjectNode mkTextStub(String name, String text) {
    var stub = JSON.createObjectNode().put(TRIMMED, true).put("chars", text.length());
    return switch (name) {
      // a command's answer or error is usually at the end of its output
      case BASH -> stub.put("head", Utils.truncate(text, BASH_KEEP_CHARS))
          .put("tail", Utils.truncateStart(text, BASH_KEEP_CHARS));
      default -> stub.put("head", Utils.truncate(text, KEEP_CHARS));
    };
  }
}
