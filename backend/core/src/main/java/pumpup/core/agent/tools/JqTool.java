package pumpup.core.agent.tools;

import module java.base;
import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;

import net.thisptr.jackson.jq.BuiltinFunctionLoader;
import net.thisptr.jackson.jq.JsonQuery;
import net.thisptr.jackson.jq.Scope;
import net.thisptr.jackson.jq.Version;
import net.thisptr.jackson.jq.Versions;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pumpup.common.Utils;
import pumpup.core.agent.sandbox.RunWorkspaceService;

import static pumpup.core.agent.sandbox.RunWorkspaceService.READ_ONLY_DIRS;

/// `jq`: evaluate a jq filter against a JSON file in the run's workspace in-JVM, avoiding a `Bash` container.
public final class JqTool {

  /// Inline output past this many characters is cut, with a note saying so.
  static final int MAX_CHARS = 20_000;
  private static final Version JQ_VERSION = Versions.JQ_1_7;
  private static final JsonMapper JSON = JsonMapper.shared();
  private static final Scope ROOT_SCOPE = mkRootScope();

  private final Path root;

  /// A `jq` tool confined to `root`.
  public JqTool(Path root) {
    this.root = root.toAbsolutePath().normalize();
  }

  /// Evaluate `query` on the JSON file at `filePath`; returns inline text cut at [#MAX_CHARS], or writes the full
  /// result to `outputPath`.
  @Tool(name = "jq", description = AgentPrompts.JQ)
  @SneakyThrows
  public String jq(
      @ToolParam(description = AgentPrompts.JQ_FILE_PATH) String filePath,
      @ToolParam(description = AgentPrompts.JQ_QUERY) String query,
      @ToolParam(description = AgentPrompts.JQ_RAW, required = false) @Nullable Boolean raw,
      @ToolParam(description = AgentPrompts.JQ_OUTPUT_PATH, required = false) @Nullable String outputPath) {
    // resolve and parse the input file, then compile the jq filter
    if (query.isBlank())
      throw new IllegalArgumentException("query must not be blank");
    var realRoot = root.toRealPath();
    var file = RunWorkspaceService.resolveWorkspaceFile(realRoot, filePath);
    var input = JSON.readTree(file);
    var compiled = JsonQuery.compile(query, JQ_VERSION);

    // run the query in a fresh child scope so variable bindings never leak across calls
    var rawOutput = Boolean.TRUE.equals(raw);
    var lines = new ArrayList<String>();
    compiled.apply(Scope.newChildScope(ROOT_SCOPE), input, node -> lines.add(formatNode(node, rawOutput)));
    var text = String.join("\n", lines);

    // write the full result to a scratch file when requested
    if (outputPath != null && !outputPath.isBlank()) {
      var target = resolveOutputTarget(realRoot, outputPath);
      Files.writeString(target, text, StandardCharsets.UTF_8);
      var size = Files.size(target);
      var rel = realRoot.relativize(target);
      return "Wrote %d value(s) (%d bytes) to %s".formatted(lines.size(), size, rel);
    }

    // otherwise return inline, cut at MAX_CHARS
    return switch (text.length() > MAX_CHARS) {
      case true ->
        "%s\n[cut at %d of %d characters]".formatted(Utils.truncate(text, MAX_CHARS), MAX_CHARS, text.length());
      case false -> text;
    };
  }

  /// Resolve `outputPath` inside `realRoot`, refusing read-only dirs, directories, and symlinks escaping the root.
  @SneakyThrows
  private static Path resolveOutputTarget(Path realRoot, String outputPath) {
    // lexical bounds, read-only dirs, and unsafe existing targets
    var candidate = realRoot.resolve(outputPath).normalize();
    if (!candidate.startsWith(realRoot) || candidate.equals(realRoot))
      throw new IllegalArgumentException("%s is outside your workspace".formatted(outputPath));
    if (READ_ONLY_DIRS.stream().anyMatch(d -> candidate.startsWith(realRoot.resolve(d))))
      throw new IllegalArgumentException("%s is read-only; write elsewhere in the workspace".formatted(outputPath));
    if (Files.isSymbolicLink(candidate) || Files.isDirectory(candidate))
      throw new IllegalArgumentException("%s cannot be overwritten".formatted(outputPath));

    // verify the deepest existing ancestor stays inside realRoot before creating missing parent dirs
    var ancestor = candidate.getParent();
    while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS))
      ancestor = ancestor.getParent();
    if (ancestor == null || !ancestor.toRealPath().startsWith(realRoot))
      throw new IllegalArgumentException("%s is outside your workspace".formatted(outputPath));
    Files.createDirectories(Objects.requireNonNull(candidate.getParent()));
    return candidate;
  }

  /// Format one emitted node: unquoted string when `rawOutput` is set, otherwise compact JSON.
  private static String formatNode(JsonNode node, boolean rawOutput) {
    return rawOutput && node.isString() ? node.asString() : JSON.writeValueAsString(node);
  }

  /// Shared immutable jq 1.7 root scope; `env/0` is not loaded by `BuiltinFunctionLoader`, keeping host env hidden.
  private static Scope mkRootScope() {
    var scope = Scope.newEmptyScope();
    BuiltinFunctionLoader.getInstance().loadFunctions(JQ_VERSION, scope);
    return scope;
  }
}
