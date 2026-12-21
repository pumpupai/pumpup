package pumpup.core.agent.sandbox;

import module java.base;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecBackend;
import org.springaicommunity.agent.common.exec.ExecHandle;
import org.springaicommunity.agent.common.exec.ExecResult;
import org.springaicommunity.agent.common.exec.ExecSpec;

import pumpup.common.Utils;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.auth.sandbox.SandboxPrincipal;

/// Shared lifecycle for the `Bash` tool's [ExecBackend] implementations ([DockerRunExecBackend] and the cloud build's):
/// permit queuing, per-call RPC token mint/revoke, timing, metrics/limit reporting, and capped output capture.
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PROTECTED)
public abstract class RunExecBackend implements ExecBackend {

  /// Per-stream capture cap — the tool truncates at 30k chars anyway; this bounds memory on a chatty command.
  static final int MAX_CAPTURE = 100 * 1024;

  /// The sandbox cap, shared across every run (`AIConfig.sandboxPermits`).
  private final Semaphore permits;
  private final AnalyticsService analytics;
  private final MeterRegistry meters;
  protected final ObjectId runId;
  private final ObjectId agentId;
  private final ObjectId projectId;
  /// The principal the run's turn runs under, read once by the caller: its plan goes on the `limits:` event, and each
  /// call's sandbox token acts for it.
  private final PUPrincipal owner;
  /// The workspace root, mounted at the same path inside and outside the sandbox.
  protected final Path root;
  /// The run's `/tmp`: a per-run dir, so uv's cache and scratch files outlive the call.
  protected final Path scratch;
  /// The agent's env values and the tenant's secrets, name → value.
  protected final Map<String, String> env;
  /// Mints each call's sandbox RPC token.
  private final SandboxGrants grants;
  /// The sandbox RPC surface's base URL as the sandbox sees it.
  protected final String rpcUrl;

  /// One INFO line per call records the sandbox target and timing; re-sets interrupt after backend cleanup.
  @Override
  public final ExecResult run(ExecSpec spec) {
    var timed = Utils.timed(() -> runPermitted(spec));
    var result = timed.first();
    log.info("sandbox run={} {} ms={} status={} exit={}", runId, target(), timed.second().toMillis(),
        result.status(), result.exitCode());
    captureLimits(result, timed.second());
    // re-set only now, once the container or exec stream is gone: sockets are interruptible channels
    if (result.status() == ExecResult.Status.INTERRUPTED)
      Thread.currentThread().interrupt();
    return result;
  }

  /// Every call counts for Stackdriver; one that hit a cap is also a `limits:` analytics event against the plan.
  private void captureLimits(ExecResult result, Duration elapsed) {
    meters.counter("pumpup.sandbox.exec", "status", result.status().name(), "exit", String.valueOf(result.exitCode()))
        .increment();
    // the two caps a call can hit: its timeout, and the memory cap (the kernel's OOM kill exits 137)
    if (result.status() == ExecResult.Status.TIMED_OUT || result.exitCode() == 137) {
      var limit = Map.<String, Object> of("run_id", runId.toString(), "agent_id", agentId.toString(),
          "project_id", projectId.toString(), "plan", owner.plan(), "status", result.status().name(), "exit",
          result.exitCode(), "ms", elapsed.toMillis());
      analytics.capture("limits:sandbox_call_limited", limit);
    }
  }

  /// Queue for a sandbox slot (the turn permit stays held meanwhile), then execute one call under it.
  private ExecResult runPermitted(ExecSpec spec) {
    try {
      permits.acquire(); // interruptible — a cancel while queued unwinds like the turn permit
    } catch (InterruptedException _) {
      return ExecResult.interrupted("", "interrupted");
    }
    try {
      return runWithGrant(spec);
    } finally {
      permits.release();
    }
  }

  /// Mint the call's sandbox RPC token, execute the command, and revoke the token whatever the outcome.
  private ExecResult runWithGrant(ExecSpec spec) {
    var token = grants.mint(new SandboxPrincipal(owner, projectId, runId, agentId));
    try {
      return execWithToken(spec, token);
    } finally {
      grants.revoke(token);
    }
  }

  /// Execute one call holding `token` for sandbox RPC calls.
  protected abstract ExecResult execWithToken(ExecSpec spec, String token);

  /// Key-value fragment logged on the call's INFO line (the image ref for Docker).
  protected abstract String target();

  /// `BashOutput` / `KillShell` are not registered, so the model never sees a background shell.
  @Override
  public final ExecHandle start(ExecSpec spec) {
    throw new UnsupportedOperationException("background shells are not supported");
  }

  /// Thread-safe byte buffer capped at [#MAX_CAPTURE] bytes, decoded as UTF-8 once after writes finish.
  public static final class BoundedOutputStream extends ByteArrayOutputStream {

    @Override
    public synchronized void write(int b) {
      if (count < MAX_CAPTURE)
        super.write(b);
    }

    @Override
    public synchronized void write(byte[] b, int off, int len) {
      var remaining = MAX_CAPTURE - count;
      if (remaining > 0)
        super.write(b, off, Math.min(len, remaining));
    }

    public synchronized String text() {
      return toString(StandardCharsets.UTF_8);
    }
  }
}
