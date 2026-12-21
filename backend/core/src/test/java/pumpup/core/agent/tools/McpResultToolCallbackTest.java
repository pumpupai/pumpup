package pumpup.core.agent.tools;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pumpup.core.agent.sandbox.RunWorkspaceService;

import static org.junit.jupiter.api.Assertions.*;

/// The decorator alone: each result is parsed from the MCP content list and saved by [ToolResults], so the model gets
/// it whole or as a preview; a failed call saves nothing.
class McpResultToolCallbackTest {

  static final JsonMapper JSON = JsonMapper.shared();

  @TempDir
  Path root;

  /// A delegate returning a fixed MCP content list, or throwing when `error` is set.
  static final class Canned implements ToolCallback {
    String result = "[]";
    boolean error = false;

    @Override
    public ToolDefinition getToolDefinition() {
      return DefaultToolDefinition.builder().name("linear_list").description("List").inputSchema("{}").build();
    }

    @Override
    public String call(String toolInput) {
      if (error)
        throw new ToolExecutionException(getToolDefinition(), new IllegalStateException("Error calling tool"));
      return result;
    }
  }

  Canned delegate = new Canned();
  ToolCallback wrapped;

  @BeforeEach
  void setUp() throws IOException {
    Files.createDirectories(root.resolve(RunWorkspaceService.RESULTS_DIR));
    wrapped = McpResultToolCallback.mkWrappedTools(root, new HashSet<>(), delegate)[0];
  }

  /// A content list of one text part per string, as `SyncMcpToolCallback` returns it (no `type`).
  static String mkContent(String... texts) {
    var parts = Arrays.stream(texts).map(t -> Map.of("text", t)).toList();
    return JSON.writeValueAsString(parts);
  }

  /// Call the wrapped tool and parse what the model gets.
  JsonNode call() {
    return JSON.readTree(wrapped.call("{}"));
  }

  /// The saved file the result names.
  JsonNode readSaved(JsonNode saved) throws IOException {
    return JSON.readTree(Files.readString(root.resolve(saved.path("path").asString())));
  }

  /// A short JSON array part comes back whole with its file's path, and the file holds it.
  @Test
  void aShortArrayIsWholeWithItsPath() throws IOException {
    delegate.result = mkContent("""
        [{"id":"LIN-1","title":"Bug"},{"id":"LIN-2","title":"Feature"}]""");

    var saved = call();

    assertEquals("results/linear_list_1.json", saved.path("path").asString());
    assertEquals("LIN-2", saved.path("result").get(1).path("id").asString());
    assertEquals(2, readSaved(saved).size());
  }

  /// A long result comes back as a preview of the saved file.
  @Test
  void aLongArrayIsPreviewed() throws IOException {
    var issues = IntStream.range(0, 500).mapToObj(i -> Map.of("id", "LIN-%d".formatted(i), "title", "Bug")).toList();
    delegate.result = mkContent(JSON.writeValueAsString(issues));

    var preview = call();

    assertEquals(500, preview.path("records").asInt());
    assertEquals("LIN-0", preview.path("first").path("id").asString());
    assertTrue(preview.path("result").isMissingNode());
    assertEquals(500, readSaved(preview).size());
  }

  /// Non-JSON text is wrapped as `{"contents": …}`; several parts become an array.
  @Test
  void textIsWrappedAndPartsBecomeAnArray() throws IOException {
    delegate.result = mkContent("Issue created");
    var text = call();
    assertEquals("Issue created", readSaved(text).path("contents").asString());
    assertEquals("Issue created", text.path("result").path("contents").asString());

    delegate.result = mkContent("first part", "{\"n\":2}");
    var saved = readSaved(call());
    assertEquals("first part", saved.get(0).asString());
    assertEquals(2, saved.get(1).path("n").asInt());
  }

  /// seq counts every saved result, so each call gets the next file.
  @Test
  void seqIncrementsAcrossCalls() {
    delegate.result = mkContent("[]");

    assertEquals("results/linear_list_1.json", call().path("path").asString());
    assertEquals("results/linear_list_2.json", call().path("path").asString());
    assertTrue(Files.exists(root.resolve("results/linear_list_1.json")));
  }

  /// A failed call propagates unchanged and saves nothing.
  @Test
  void aFailedCallSavesNothing() throws IOException {
    delegate.error = true;

    var ex = assertThrows(ToolExecutionException.class, () -> wrapped.call("{}"));

    assertEquals("Error calling tool", ex.getCause().getMessage());
    try (var files = Files.list(root.resolve(RunWorkspaceService.RESULTS_DIR))) {
      assertEquals(0, files.count());
    }
  }

  /// With no workspace (the assistant), a result that fits comes back whole as JSON.
  @Test
  void withoutAWorkspaceASmallResultIsWhole() {
    delegate.result = mkContent("""
        [{"id":"LIN-1","title":"Bug"}]""");
    var chatTool = McpResultToolCallback.mkWrappedTools(null, new HashSet<>(), delegate)[0];

    var result = JSON.readTree(chatTool.call("{}"));

    assertEquals("LIN-1", result.get(0).path("id").asString());
  }

  /// With no workspace, a result past the cap comes back cut as a JSON string, so it still parses.
  @Test
  void withoutAWorkspaceALargeResultIsCutAndStillJson() {
    var body = "x".repeat(McpResultToolCallback.MAX_CHARS);
    delegate.result = mkContent("[{\"body\":\"%s\"}]".formatted(body));
    var chatTool = McpResultToolCallback.mkWrappedTools(null, new HashSet<>(), delegate)[0];

    var result = JSON.readTree(chatTool.call("{}"));

    var text = result.path("text").asString();
    assertEquals(McpResultToolCallback.MAX_CHARS, text.length());
    assertTrue(text.startsWith("[{\"body\":\"xxx"));
    assertEquals("%d of %d characters".formatted(McpResultToolCallback.MAX_CHARS, body.length() + 13),
        result.path("cut").asString());
  }
}
