package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/// Hosted-agent tuning (`app.agent`). Auto-bound via the `pumpup.infra.config` scan.
///
/// @param model Gemini model id, passed as a string (newer ids than `GoogleGenAiChatModel.ChatModel` knows).
/// @param thinkingLevel Gemini 3 thinking level for every agent turn.
/// @param maxOutputTokens Output cap per model call, thinking included; a call that hits it fails the attempt.
/// @param recentEvents Event-history prefix shown on a run's first turn; older history is behind the read tool.
/// @param compactAtTokens Estimated text tokens of a run's replay that start a compaction.
/// @param keepTokens The newest turns a compaction keeps, by estimated text tokens; older ones are summarised.
/// @param braveApiKey Brave Search API key behind the `WebSearch` tool.
/// @param webFetchSafetyCheck Whether `WebFetch` checks fetched domains against `claude.ai`'s domain safety API.
/// @param workspaceTtl How long a finished run's workspace dir outlives its last change before the daily sweep.
/// @param sandbox The `Bash` tool's one-shot container.
@Validated
@ConfigurationProperties(prefix = "app.agent")
public record AgentProps(
    @NotBlank String model,
    @NotBlank String thinkingLevel,
    @Positive int maxOutputTokens,
    @Positive int recentEvents,
    @Positive int compactAtTokens,
    @Positive int keepTokens,
    @Nullable String braveApiKey,
    boolean webFetchSafetyCheck,
    @NotNull Duration workspaceTtl,
    @NotNull @Valid Sandbox sandbox) {

  /// `app.agent.sandbox` — sandbox inputs for the `Bash` tool; timeouts are the tool's own (`ExecSpec`).
  ///
  /// @param backend Execution backend: `docker` (one-shot container per call); the cloud build adds its own.
  /// @param image Sandbox image ref, never pulled by the app: the host must have it already.
  /// @param memory Container memory cap (e.g. `512MB`).
  /// @param cpus Container CPU cap, in cores.
  /// @param pids Container process-count cap.
  /// @param runtime Docker runtime the daemon has registered: `runc` by default, or gVisor's `runsc`.
  /// @param maxConcurrent Sandbox containers in flight across all turns; the VM's RAM and CPU size it.
  /// @param workspacePath Root of the run workspaces, `<path>/<runId>`.
  /// @param scratchPath Root of the per-run `/tmp` dirs, `<path>/<runId>`.
  /// @param workspaceQuota Per-run hard cap on its workspace dir — an ext4 project quota the prepare helper sets.
  /// @param scratchQuota Per-run hard cap on its `/tmp` dir, same mechanism.
  /// @param workspaceInodes Per-run hard cap on the workspace dir's file count, same mechanism.
  /// @param scratchInodes Per-run hard cap on the `/tmp` dir's file count, same mechanism.
  /// @param rpcHost Hostname the sandbox uses to reach the sandbox RPC connector (`host.docker.internal` or
  ///        `127.0.0.1`).
  /// @param rpcPort Port of the sandbox RPC connector, which Python in the container calls; `0` binds any free port.
  public record Sandbox(
      @NotBlank String backend,
      @NotBlank String image,
      @NotNull DataSize memory,
      @Positive double cpus,
      @Positive int pids,
      @NotBlank String runtime,
      @Positive int maxConcurrent,
      @NotBlank String workspacePath,
      @NotBlank String scratchPath,
      @NotNull DataSize workspaceQuota,
      @NotNull DataSize scratchQuota,
      @Positive int workspaceInodes,
      @Positive int scratchInodes,
      @NotBlank String rpcHost,
      @PositiveOrZero int rpcPort) {
  }
}
