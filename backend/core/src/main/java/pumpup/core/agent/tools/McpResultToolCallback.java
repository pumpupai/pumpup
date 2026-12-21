package pumpup.core.agent.tools;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/// An MCP tool whose result goes to the model as JSON. With a run workspace, the result is saved by
/// [ToolResults]; a failed call saves nothing. Without one, the result is cut.
///
/// @param root The workspace root, absolute and normalised; null for the assistant, which has no workspace.
/// @param called Gets the tool's name on each call; shared by the tools of one turn.
/// @param delegate The MCP tool.
public record McpResultToolCallback(@Nullable Path root, Set<String> called, ToolCallback delegate)
    implements
      ToolCallback {

  /// The most of a result's JSON text the model gets without a workspace.
  static final int MAX_CHARS = 20_000;

  private static final JsonMapper JSON = JsonMapper.shared();

  /// Wrap each delegate for `root`, or for a chat with no workspace when null; each call adds its name to `called`.
  public static ToolCallback[] mkWrappedTools(@Nullable Path root, Set<String> called, ToolCallback... delegates) {
    var normalised = Optional.ofNullable(root).map(r -> r.toAbsolutePath().normalize()).orElse(null);
    return Arrays.stream(delegates).map(d -> new McpResultToolCallback(normalised, called, d))
        .toArray(ToolCallback[]::new);
  }

  /// The delegate's, unchanged: tool search indexes the same name and description.
  @Override
  public ToolDefinition getToolDefinition() {
    return delegate.getToolDefinition();
  }

  /// The delegate's, unchanged.
  @Override
  public ToolMetadata getToolMetadata() {
    return delegate.getToolMetadata();
  }

  /// The context-less overload some callers use; the result is handled the same.
  @Override
  public String call(String toolInput) {
    return call(toolInput, null);
  }

  /// Run the tool and return its result: the saved file's [ToolResults.Saved], or the JSON, cut past
  /// [#MAX_CHARS]. A failed save is a [ToolExecutionException].
  @Override
  public String call(String toolInput, @Nullable ToolContext toolContext) {
    // before the call: a failed call is still a use of the tool
    called.add(getToolDefinition().name());
    var toolRes = delegate.call(toolInput, toolContext);
    var json = mkJson(toolRes);
    return switch (root) {
      case null -> mkCut(JSON.writeValueAsString(json));
      case Path r -> {
        var saved = saveResult(r, json);
        yield JSON.writeValueAsString(saved);
      }
    };
  }

  /// `text` whole when it fits, else its start as a JSON string, so the result still parses as JSON.
  private static String mkCut(String text) {
    return switch (text.length() > MAX_CHARS) {
      case true -> {
        var cut = JSON.createObjectNode()
            .put("text", text.substring(0, MAX_CHARS))
            .put("cut", "%d of %d characters".formatted(MAX_CHARS, text.length()));
        yield JSON.writeValueAsString(cut);
      }
      case false -> text;
    };
  }

  /// The tool result as one JSON object or array.
  private static JsonNode mkJson(String result) {
    // `SyncMcpToolCallback` returns the MCP content list without each part's `type`: a text part is the one with a
    // top-level `text`; the others (image, resource) carry nothing
    var parts = JSON.readTree(result).values().stream()
        .filter(part -> part.has("text"))
        .map(part -> ToolResults.mkParsed(part.path("text").asString()))
        .toList();
    // one object or array part as is, one other part wrapped, any other count as an array
    return switch (parts) {
      case List<JsonNode> one when one.size() == 1 && one.getFirst().isContainer() -> one.getFirst();
      case List<JsonNode> one when one.size() == 1 -> JSON.createObjectNode().set("contents", one.getFirst());
      case List<JsonNode> many -> JSON.createArrayNode().addAll(many);
    };
  }

  /// Save `json` with [ToolResults#save], a failed save as the tool's [ToolExecutionException].
  private ToolResults.Saved saveResult(Path root, JsonNode json) {
    try {
      return ToolResults.save(root, getToolDefinition().name(), json);
    } catch (UncheckedIOException e) {
      throw new ToolExecutionException(getToolDefinition(), new IllegalStateException(e.getMessage(), e));
    }
  }

}
