package pumpup.core.agent.tools;

import module java.base;

import net.thisptr.jackson.jq.exception.JsonQueryException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.core.JacksonException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Unit tests for [JqTool]: filtering, raw output, inline truncation, file output, confinement, and env lockout.
class JqToolTest {

  @Test
  void filtersAndAggregatesWorkspaceJson(@TempDir Path root) throws IOException {
    var resultsDir = Files.createDirectories(root.resolve("results"));
    Files.writeString(resultsDir.resolve("mcp_1.json"),
        """
            {"items": [{"id": 1, "name": "Alpha", "active": true}, {"id": 2, "name": "Beta", "active": false}, {"id": 3, "name": "Gamma", "active": true}]}""");
    var tool = new JqTool(root);

    var filtered = tool.jq("results/mcp_1.json", "[.items[] | select(.active) | .name]", false, null);
    assertThat(filtered).isEqualTo("""
        ["Alpha","Gamma"]""");

    var multi = tool.jq("results/mcp_1.json", ".items[] | select(.active) | .name", false, null);
    assertThat(multi).isEqualTo("\"Alpha\"\n\"Gamma\"");

    var raw = tool.jq("results/mcp_1.json", ".items[] | select(.active) | .name", true, null);
    assertThat(raw).isEqualTo("Alpha\nGamma");
  }

  @Test
  void truncatesLargeInlineOutput(@TempDir Path root) throws IOException {
    Files.writeString(root.resolve("seed.json"), "null");
    var tool = new JqTool(root);

    var out = tool.jq("seed.json", "range(5000)", false, null);

    assertThat(out).contains("\n[cut at %d of ".formatted(JqTool.MAX_CHARS));
    var body = out.substring(0, out.lastIndexOf('\n'));
    assertThat(body).hasSize(JqTool.MAX_CHARS);
  }

  @Test
  void writesFullResultToOutputPath(@TempDir Path root) throws IOException {
    Files.writeString(root.resolve("seed.json"), "null");
    var tool = new JqTool(root);

    var summary = tool.jq("seed.json", "range(5000)", false, "out/numbers.txt");

    assertThat(summary).contains("5000 value(s)").contains("out/numbers.txt");
    var written = Files.readString(root.resolve("out/numbers.txt"));
    assertThat(written.length()).isGreaterThan(JqTool.MAX_CHARS);
    assertThat(written).startsWith("0\n1\n2\n").endsWith("\n4999");
  }

  @Test
  void refusesReadOnlyDirsAndEscapes(@TempDir Path root, @TempDir Path outside) throws IOException {
    Files.createDirectories(root.resolve("results"));
    Files.createDirectories(root.resolve("input"));
    Files.writeString(root.resolve("data.json"), "{\"a\":1}");
    var secret = outside.resolve("secret.json");
    Files.writeString(secret, "{\"secret\":true}");
    Files.createSymbolicLink(root.resolve("escape.json"), secret);
    Files.createSymbolicLink(root.resolve("escape_dir"), outside);
    var tool = new JqTool(root);

    assertThatThrownBy(() -> tool.jq("data.json", ".", false, "results/out.json"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("read-only");
    assertThatThrownBy(() -> tool.jq("data.json", ".", false, "input/out.json"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("read-only");
    assertThatThrownBy(() -> tool.jq("data.json", ".", false, "../outside.json"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outside");
    assertThatThrownBy(() -> tool.jq("data.json", ".", false, "escape_dir/out.json"))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("outside");
    assertThatThrownBy(() -> tool.jq("../" + secret.getFileName(), ".", false, null))
        .isInstanceOfAny(IllegalArgumentException.class, NoSuchFileException.class);
    assertThatThrownBy(() -> tool.jq("escape.json", ".", false, null))
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not a file in your workspace");
  }

  @Test
  void surfacesErrorsForMissingFileInvalidJsonAndBadQuery(@TempDir Path root) throws IOException {
    Files.writeString(root.resolve("bad.json"), "{not json");
    Files.writeString(root.resolve("ok.json"), "{\"a\":1}");
    var tool = new JqTool(root);

    assertThatThrownBy(() -> tool.jq("missing.json", ".", false, null))
        .isInstanceOf(NoSuchFileException.class);
    assertThatThrownBy(() -> tool.jq("bad.json", ".", false, null))
        .isInstanceOf(JacksonException.class);
    assertThatThrownBy(() -> tool.jq("ok.json", ".[", false, null))
        .isInstanceOf(JsonQueryException.class);
  }

  @Test
  void blocksHostEnvAccess(@TempDir Path root) throws IOException {
    Files.writeString(root.resolve("ok.json"), "{}");
    var tool = new JqTool(root);

    assertThatThrownBy(() -> tool.jq("ok.json", "env", false, null))
        .isInstanceOf(JsonQueryException.class);
    assertThatThrownBy(() -> tool.jq("ok.json", "$ENV", false, null))
        .isInstanceOf(JsonQueryException.class);
  }
}
