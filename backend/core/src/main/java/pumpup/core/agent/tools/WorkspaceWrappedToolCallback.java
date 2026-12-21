package pumpup.core.agent.tools;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.DefaultToolDefinition;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.ai.util.JsonHelper;

import static pumpup.core.agent.sandbox.RunWorkspaceService.READ_ONLY_DIRS;

/// Workspace rules the agent-utils tools lack: the write tools may not touch the input dirs (a
/// [ToolExecutionException], handed to the model as its message), and `Bash` gets our description. Confinement to
/// the root and resolving a relative path against it are the tools' own (`FileSystemTools.workspace`). The
/// read-only rule here polices the JVM's own tools; the sandbox side is the kernel's (`:ro` mounts in
/// [pumpup.core.agent.sandbox.DockerRunExecBackend]).
///
/// @param root The workspace root, absolute and normalised.
/// @param scrubber Removes the tenant's secret values from every result.
/// @param delegate The real tool.
public record WorkspaceWrappedToolCallback(Path root, SecretScrubber scrubber, ToolCallback delegate)
    implements
      ToolCallback {

  private static final JsonHelper JSON = new JsonHelper();
  private static final Set<String> WRITE_TOOLS = Set.of("Write", "Edit");
  /// Upstream `Bash` is Claude-Code/git/PR text; ours says what the sandbox is, what is in it and how to use it.
  private static final String BASH_DESC = """
      Run a bash command in a throwaway sandboxed Linux container (unprivileged, no root; network available). \
      Your workspace is mounted at the same absolute path and is the working directory; input/, working/, output/, \
      agent/, project/, extracted/ and mcp/ are read-only there too.
      Toolbox: Python 3.14 (run it with uv run) with msgspec, pandas, polars, duckdb, numpy, openpyxl, pypdf, python-docx, pyyaml, httpx2 (the httpx API), \
      requests, Pillow (PIL), beautifulsoup4 (bs4); time zones: stdlib zoneinfo; uv; jq, rg, curl, ImageMagick (magick), \
      poppler-utils (pdftotext, pdfinfo) and the core unix tools.
      Use modern Python and the stdlib (pathlib, zoneinfo, match, f-strings), not older idioms.
      Prefer python for data work; call the CLIs directly for what they do best. Run python inline with a heredoc:
      uv run - <<'EOF'
      import pandas as pd
      print(pd.read_csv("input/sales.csv").describe())
      EOF
      or Write a script to the workspace first and run `uv run script.py`. Extra packages: `uv run --with <pkg> ...`, \
      or PEP 723 inline metadata in a script. The toolbox packages are always there: never declare or pin them.
      For plain file reads and edits use Read/Write/Edit/Grep, and for querying JSON files use jq instead.
      Set a timeout on every network call, well below the command timeout (`httpx2.get(url, timeout=30)`, \
      `curl --max-time 30`): a call with none can hang until the command is killed.
      Output is truncated at 30000 chars. timeout is in ms: default 120000, max 600000. runInBackground is not supported.""";
  private static final Map<String, String> DESCRIPTIONS = Map.of("Bash", BASH_DESC);

  /// Wrap each delegate for `root`.
  public static ToolCallback[] mkWrappedTools(Path root, SecretScrubber scrubber, ToolCallback... delegates) {
    var normalised = root.toAbsolutePath().normalize();
    return Arrays.stream(delegates).map(d -> new WorkspaceWrappedToolCallback(normalised, scrubber, d))
        .toArray(ToolCallback[]::new);
  }

  /// The delegate's definition, with the description replaced for the tools in [#DESCRIPTIONS].
  @Override
  public ToolDefinition getToolDefinition() {
    var def = delegate.getToolDefinition();
    return switch (DESCRIPTIONS.get(def.name())) {
      case null -> def;
      case String desc -> DefaultToolDefinition.builder().name(def.name()).description(desc)
          .inputSchema(def.inputSchema()).build();
    };
  }

  /// Unchanged from the delegate — only the definition's description differs.
  @Override
  public ToolMetadata getToolMetadata() {
    return delegate.getToolMetadata();
  }

  /// The context-less overload some callers use; the write check runs regardless.
  @Override
  public String call(String toolInput) {
    return call(toolInput, null);
  }

  /// Enforce the write rule, run the delegate, then scrub its result.
  @Override
  public String call(String toolInput, @Nullable ToolContext toolContext) {
    var args = Objects.requireNonNull(JSON.fromJson(toolInput, Map.class), "tool input");
    checkWrite(args);
    var result = delegate.call(toolInput, toolContext);
    // here, so the model, the session transcript and the analytics span all get the scrubbed text
    return scrubber.scrub(result);
  }

  /// Reject a write into a read-only dir: the next sync would silently undo it in an input dir, and mcp/ holds the
  /// MCP tool results as returned.
  private void checkWrite(Map<?, ?> args) {
    if (!WRITE_TOOLS.contains(getToolDefinition().name()))
      return;
    if (!(args.get("filePath") instanceof String p))
      return;
    // a relative path resolves against the root, as the tool resolves it
    var path = root.resolve(p).normalize();
    var readOnly = READ_ONLY_DIRS.stream().anyMatch(d -> path.startsWith(root.resolve(d)));
    if (readOnly)
      throw new ToolExecutionException(getToolDefinition(), new IllegalArgumentException(
          "%s is read-only; write elsewhere in the workspace".formatted(p)));
  }
}
