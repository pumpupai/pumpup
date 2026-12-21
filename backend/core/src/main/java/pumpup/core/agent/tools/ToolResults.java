package pumpup.core.agent.tools;

import module java.base;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import pumpup.common.Utils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.StringNode;

import pumpup.core.agent.sandbox.RunWorkspaceService;

/// What the model sees of a tool's JSON result: saved to the run workspace under `results/` and given whole when
/// short, else a preview (record count, keys and the first item, cut when long).
public final class ToolResults {

  /// The most of a result's JSON text the model gets whole.
  static final int INLINE_CHARS = 10_000;
  /// The most of a preview's `first` shown before it is cut and marked `truncated`.
  static final int PREVIEW_CHARS = 4000;

  private static final JsonMapper JSON = JsonMapper.shared();

  /// What the model gets for a saved result.
  public sealed interface Saved permits Whole, Preview {
  }

  /// A short result, whole.
  ///
  /// @param path The file holding the result, workspace-relative.
  /// @param result The result.
  public record Whole(String path, JsonNode result) implements Saved {
  }

  /// What the model sees instead of the whole value.
  ///
  /// @param path The file holding the whole value, workspace-relative; null when none was saved.
  /// @param records The item count of an array; null for an object.
  /// @param keys The first item's keys, when it is an object.
  /// @param first The first item, or its JSON cut short; null for an empty array.
  /// @param truncated Whether `first` was cut.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Preview(@Nullable String path, @Nullable Integer records,
      @JsonInclude(JsonInclude.Include.NON_EMPTY) Collection<String> keys, @Nullable JsonNode first,
      boolean truncated) implements Saved {
  }

  private ToolResults() {
  }

  /// Save `json` as the run's next result file of `tool` under `root`; whole when short, else its preview. A failed
  /// save is an [UncheckedIOException].
  public static Saved save(Path root, String tool, JsonNode json) {
    var path = writeResult(root, tool, json);
    var text = JSON.writeValueAsString(json);
    return switch (text.length() > INLINE_CHARS) {
      case true -> mkPreview(path, json, PREVIEW_CHARS);
      case false -> new Whole(path, json);
    };
  }

  /// Write `json` to `results/<tool>_<seq>.json` under `root`; returns its workspace-relative path.
  private static String writeResult(Path root, String tool, JsonNode json) {
    var dir = root.resolve(RunWorkspaceService.RESULTS_DIR);
    // seq run-wide over every tool: the dir is read-only to the model, so its file count is ours alone
    try (var files = Files.list(dir)) {
      var file = dir.resolve("%s_%d.json".formatted(tool, files.count() + 1));
      // pretty-printed, so Read and Grep see one field per line
      Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(json));
      return root.relativize(file).toString();
    } catch (IOException e) {
      throw new UncheckedIOException(
          "The tool call ran but its result could not be saved to the workspace: %s".formatted(e.getMessage()), e);
    }
  }

  /// `text` as JSON; non-JSON text as a JSON string.
  public static JsonNode mkParsed(String text) {
    try {
      return JSON.readTree(text);
    } catch (JacksonException _) {
      return StringNode.valueOf(text);
    }
  }

  /// The preview of `json`, its first item cut past `maxChars`.
  public static Preview mkPreview(@Nullable String path, JsonNode json, int maxChars) {
    // an empty array has no first item; an array shows its size and first item; an object is its own first item
    return switch (json) {
      case ArrayNode items when items.isEmpty() -> new Preview(path, 0, List.of(), null, false);
      case ArrayNode items -> mkCapped(path, items.size(), items.get(0), maxChars);
      default -> mkCapped(path, null, json, maxChars);
    };
  }

  /// A preview showing `first`, cut when it is long.
  private static Preview mkCapped(@Nullable String path, @Nullable Integer records, JsonNode first, int maxChars) {
    // over maxChars, `first` becomes its JSON text cut to that length
    var text = JSON.writeValueAsString(first);
    var truncated = text.length() > maxChars;
    var cutText = Utils.truncate(text, maxChars);
    var cut = StringNode.valueOf(cutText);
    return new Preview(path, records, first.propertyNames(), truncated ? cut : first, truncated);
  }
}
