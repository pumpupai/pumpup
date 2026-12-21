package pumpup.core.agent.tools;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.agent.tools.ToolResults.Preview;
import pumpup.core.agent.tools.ToolResults.Whole;

import static org.junit.jupiter.api.Assertions.*;

/// A saved result is whole up to [ToolResults#INLINE_CHARS], a preview past it; files are numbered run-wide.
class ToolResultsTest {

  static final JsonMapper JSON = JsonMapper.shared();

  @TempDir
  Path root;

  @BeforeEach
  void setUp() throws IOException {
    Files.createDirectories(root.resolve(RunWorkspaceService.RESULTS_DIR));
  }

  /// The file a saved result names, parsed.
  JsonNode readSaved(String path) throws IOException {
    return JSON.readTree(Files.readString(root.resolve(path)));
  }

  /// A short result comes back whole, and the file holds the same.
  @Test
  void aShortResultIsWhole() throws IOException {
    JsonNode rows = JSON.valueToTree(List.of(Map.of("id", "a1", "price", 90)));

    var saved = ToolResults.save(root, "findRows", rows);

    var whole = assertInstanceOf(Whole.class, saved);
    assertEquals("results/findRows_1.json", whole.path());
    assertEquals(rows, whole.result());
    assertEquals(rows, readSaved(whole.path()));
  }

  /// A long array comes back as a preview: count, keys and the first item; the file holds it all.
  @Test
  void aLongArrayIsPreviewed() throws IOException {
    var items = IntStream.range(0, 500).mapToObj(i -> Map.of("id", "a%d".formatted(i), "price", i)).toList();
    JsonNode rows = JSON.valueToTree(items);

    var saved = ToolResults.save(root, "findRows", rows);

    var preview = assertInstanceOf(Preview.class, saved);
    assertEquals("results/findRows_1.json", preview.path());
    assertEquals(500, preview.records());
    assertEquals(Set.of("id", "price"), Set.copyOf(preview.keys()));
    assertEquals("a0", preview.first().path("id").asString());
    assertFalse(preview.truncated());
    assertEquals(500, readSaved(preview.path()).size());
  }

  /// A long object is its own first item, cut to its JSON text and marked.
  @Test
  void aLongObjectIsCut() {
    JsonNode body = JSON.valueToTree(Map.of("body", "x".repeat(ToolResults.INLINE_CHARS)));

    var preview = assertInstanceOf(Preview.class, ToolResults.save(root, "notion_get", body));

    assertNull(preview.records());
    assertTrue(preview.truncated());
    assertEquals(ToolResults.PREVIEW_CHARS, preview.first().asString().length());
  }

  /// seq counts every saved result, whatever the tool.
  @Test
  void seqIsRunWide() {
    var empty = JSON.createArrayNode();

    var first = assertInstanceOf(Whole.class, ToolResults.save(root, "findRows", empty));
    var second = assertInstanceOf(Whole.class, ToolResults.save(root, "linear_list", empty));

    assertEquals("results/findRows_1.json", first.path());
    assertEquals("results/linear_list_2.json", second.path());
  }
}
