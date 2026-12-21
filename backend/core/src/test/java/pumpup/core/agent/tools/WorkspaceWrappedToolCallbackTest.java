package pumpup.core.agent.tools;

import module java.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;

import pumpup.core.agent.sandbox.RunWorkspaceService;

import static org.junit.jupiter.api.Assertions.*;

/// The wrapper alone: writes into the input dirs are refused as [ToolExecutionException]s, and a relative path
/// reaches the delegate rooted (root confinement is the library's, covered in `RunAgentServiceTest`).
class WorkspaceWrappedToolCallbackTest {

  @TempDir
  Path root;

  /// A delegate that records the input it was called with.
  static final class Recording implements ToolCallback {
    final String name;
    String lastInput = "";
    String result = "ok";

    Recording(String name) {
      this.name = name;
    }

    @Override
    public ToolDefinition getToolDefinition() {
      return DefaultToolDefinition.builder().name(name).description(name).inputSchema("{}").build();
    }

    @Override
    public String call(String toolInput) {
      lastInput = toolInput;
      return result;
    }
  }

  /// Wrap one recording delegate named `tool` for the temp root, with one secret to scrub.
  private ToolCallback wrapped(Recording delegate) {
    var scrubber = SecretScrubber.mkScrubber(Map.of("STRIPE_KEY", "sk_test_12345678"));
    return WorkspaceWrappedToolCallback.mkWrappedTools(root, scrubber, delegate)[0];
  }

  /// A secret value in the delegate's result comes back as its marker.
  @Test
  void aSecretInTheResultIsScrubbed() {
    var read = new Recording("Read");
    read.result = "1\tKEY=sk_test_12345678";

    var result = wrapped(read).call("{\"filePath\":\"%s\"}".formatted(root.resolve("notes.md")));

    assertEquals("1\tKEY=[secret:STRIPE_KEY]", result);
  }

  /// A read call passes through to the delegate unchanged, inside an input dir too.
  @Test
  void aReadDelegates() {
    var read = new Recording("Read");
    var attachment = root.resolve(RunWorkspaceService.OUTPUT_DIR).resolve("brief.txt");
    var input = "{\"filePath\":\"%s\"}".formatted(attachment);

    assertEquals("ok", wrapped(read).call(input));
    assertEquals(input, read.lastInput);
  }

  /// `Write` and `Edit` targeting `input/`, `working/`, `output/`, `agent/`, `project/`, `extracted/` or the JVM's
  /// `results/` are refused before reaching the delegate.
  @Test
  void writesIntoTheInputDirsAreRefused() {
    var write = new Recording("Write");
    var edit = new Recording("Edit");
    var attachment = root.resolve(RunWorkspaceService.OUTPUT_DIR).resolve("brief.txt");
    var agentFile = root.resolve(RunWorkspaceService.AGENT_DIR).resolve("spec.md");

    var ex = assertThrows(ToolExecutionException.class,
        () -> wrapped(write).call("{\"filePath\":\"%s\",\"content\":\"x\"}".formatted(attachment)));
    assertTrue(ex.getMessage().contains("read-only"), ex.getMessage());
    assertThrows(ToolExecutionException.class, () -> wrapped(edit).call(
        "{\"filePath\":\"%s\",\"old_string\":\"a\",\"new_string\":\"b\"}".formatted(agentFile)));
    for (var dir : List.of(RunWorkspaceService.INPUT_DIR, RunWorkspaceService.WORKING_DIR,
        RunWorkspaceService.PROJECT_DIR)) {
      var runFile = root.resolve(dir).resolve("brief.txt");
      assertThrows(ToolExecutionException.class,
          () -> wrapped(write).call("{\"filePath\":\"%s\",\"content\":\"x\"}".formatted(runFile)));
    }
    var mirror = root.resolve(RunWorkspaceService.EXTRACTED_DIR).resolve("output/brief.txt.txt");
    assertThrows(ToolExecutionException.class,
        () -> wrapped(write).call("{\"filePath\":\"%s\",\"content\":\"x\"}".formatted(mirror)));
    var savedResult = root.resolve(RunWorkspaceService.RESULTS_DIR).resolve("linear_list_1.json");
    assertThrows(ToolExecutionException.class,
        () -> wrapped(write).call("{\"filePath\":\"%s\",\"content\":\"x\"}".formatted(savedResult)));
    assertEquals("", write.lastInput);
    assertEquals("", edit.lastInput);
  }

  /// `Bash` gets our description with the name and schema kept; other tools are untouched.
  @Test
  void bashDescriptionIsSwappedNameAndSchemaKept() {
    var def = wrapped(new Recording("Bash")).getToolDefinition();
    assertEquals("Bash", def.name());
    assertEquals("{}", def.inputSchema());
    assertTrue(def.description().contains("sandbox"));
    assertEquals("Read", wrapped(new Recording("Read")).getToolDefinition().description(), "others untouched");
  }

  /// A relative `Write` into an input dir is refused like an absolute one.
  @Test
  void relativeWritesIntoTheInputDirsAreRefused() {
    var write = new Recording("Write");

    assertThrows(ToolExecutionException.class,
        () -> wrapped(write).call("{\"filePath\":\"output/x.txt\",\"content\":\"x\"}"));
    assertEquals("", write.lastInput);
  }
}
