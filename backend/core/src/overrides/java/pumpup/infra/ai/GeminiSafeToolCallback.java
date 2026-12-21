package pumpup.infra.ai;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

/// Makes MCP and our own tool schemas acceptable to Spring AI's Gemini converter and Vertex (spring-ai#5640).
/// Delete this and its call sites once upstream sends `parametersJsonSchema` (spring-ai#7071).
///
/// | Rewrite                              | Why                                         | Seen in                     |
/// |--------------------------------------|---------------------------------------------|-----------------------------|
/// | inline `#/$defs/X` references        | the converter rejects `$defs`               | Google's MCP servers, ours  |
/// | drop `null` values                   | the schema builder rejects them             | Attio `"default": null`     |
/// | `type` array → one type + `nullable` | single-valued `type`; no `items` by `anyOf` | HeyReach `["array","null"]` |
/// | `type` array → `anyOf`               | a real union                                | GitHub `issue_fields` |
///
/// @param delegate The wrapped tool.
public record GeminiSafeToolCallback(ToolCallback delegate) implements ToolCallback {

  private static final JsonMapper JSON = JsonMapper.shared();
  private static final String DEFS_REF = "#/$defs/";
  private static final StringNode NULL_TYPE = StringNode.valueOf("null");

  /// Wrap each delegate.
  public static ToolCallback[] mkWrappedTools(ToolCallback... delegates) {
    return Arrays.stream(delegates).map(GeminiSafeToolCallback::new).toArray(ToolCallback[]::new);
  }

  /// The delegate's, with the input schema made safe for Gemini by [#mkSafeSchema].
  @Override
  public ToolDefinition getToolDefinition() {
    var def = delegate.getToolDefinition();
    var schema = mkSafeSchema(def.inputSchema());
    return DefaultToolDefinition.builder().name(def.name()).description(def.description()).inputSchema(schema)
        .build();
  }

  /// `schema` without its top-level `$defs` or any `null` value, each `#/$defs/X` reference replaced by `X`, and
  /// each `type` array replaced by its one non-null type or by `anyOf`.
  static String mkSafeSchema(String schema) {
    var root = (ObjectNode) JSON.readTree(schema);
    var defs = switch (root.remove("$defs")) {
      case null -> JSON.createObjectNode();
      case JsonNode d -> d;
    };
    var safe = mkSafe(root, defs);
    return JSON.writeValueAsString(safe);
  }

  /// A copy of `node` with each reference resolved against `defs`, the definitions themselves resolved in turn,
  /// every `null` object value dropped, and every `type` array made a single type or an `anyOf` of single types.
  private static JsonNode mkSafe(JsonNode node, JsonNode defs) {
    // a reference object's other keys are dropped: the definition replaces the whole object
    return switch (node) {
      case ObjectNode o when o.get("$ref") instanceof StringNode ref && ref.stringValue().startsWith(DEFS_REF) ->
        mkSafe(defs.required(ref.stringValue().substring(DEFS_REF.length())), defs);
      case ObjectNode o -> {
        var copy = JSON.createObjectNode();
        o.properties().stream()
            .filter(e -> !e.getValue().isNull())
            .forEach(e -> copy.set(e.getKey(), mkSafe(e.getValue(), defs)));
        // one non-null type stays `type`, since Vertex refuses `items` beside `anyOf`; several become `anyOf`;
        // a `"null"` entry becomes `nullable`
        if (copy.get("type") instanceof ArrayNode types) {
          var nonNull = types.values().stream().filter(t -> !t.equals(NULL_TYPE)).toList();
          copy.remove("type");
          switch (nonNull.size()) {
            case 1 -> copy.set("type", nonNull.getFirst());
            default -> {
              var anyOf = copy.putArray("anyOf");
              nonNull.forEach(t -> anyOf.addObject().set("type", t));
            }
          }
          if (types.values().contains(NULL_TYPE))
            copy.put("nullable", true);
        }
        yield copy;
      }
      case ArrayNode a -> JSON.createArrayNode().addAll(a.values().stream().map(v -> mkSafe(v, defs)).toList());
      default -> node;
    };
  }

  /// The delegate's, unchanged.
  @Override
  public ToolMetadata getToolMetadata() {
    return delegate.getToolMetadata();
  }

  @Override
  public String call(String toolInput) {
    return delegate.call(toolInput);
  }

  @Override
  public String call(String toolInput, @Nullable ToolContext toolContext) {
    return delegate.call(toolInput, toolContext);
  }
}
