package pumpup.core.agent.sandbox;

import module java.base;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecResult;
import org.springaicommunity.agent.common.exec.ExecSpec;
import tools.jackson.databind.ObjectMapper;

import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.properties.K8sSandboxProps;

import static pumpup.core.agent.sandbox.RunWorkspaceService.READ_ONLY_DIRS;

/// The `Bash` tool's K8s [RunExecBackend]: runs each call via `pods/exec` in the pod's sandbox container, through
/// its [#WRAPPER] command. Sync only — background shells are refused.
public final class K8sRunExecBackend extends RunExecBackend {

  /// The sandbox container's command: it reads a [SandboxExecReq] from stdin and runs the command; it kills the
  /// command when stdin closes.
  static final String WRAPPER = "/usr/local/bin/sandbox-exec";

  private final KubernetesClient k8s;
  private final ObjectMapper json;
  private final K8sSandboxProps k8sProps;

  public K8sRunExecBackend(KubernetesClient k8s, ObjectMapper json, Semaphore permits, K8sSandboxProps k8sProps,
      AnalyticsService analytics, MeterRegistry meters, ObjectId runId, ObjectId agentId, ObjectId projectId,
      PUPrincipal owner, Path root, Path scratch, Map<String, String> env, SandboxGrants grants, String rpcUrl) {
    super(permits, analytics, meters, runId, agentId, projectId, owner, root, scratch, env, grants, rpcUrl);
    this.k8s = k8s;
    this.json = json;
    this.k8sProps = k8sProps;
  }

  @Override
  protected String target() {
    return "pod=%s/%s container=%s".formatted(k8sProps.namespace(), k8sProps.podName(), k8sProps.container());
  }

  /// Open the `pods/exec` stream, write the stdin JSON payload, and await the process exit code within the timeout.
  @Override
  protected ExecResult execWithToken(ExecSpec spec, String token) {
    var payload = mkPayload(spec, token);
    var out = new BoundedOutputStream();
    var err = new BoundedOutputStream();
    var namespace = Objects.requireNonNull(k8sProps.namespace());
    var podName = Objects.requireNonNull(k8sProps.podName());
    // open pods/exec into the sandbox container; newline-delimited JSON lets the wrapper start without waiting for EOF
    try (var watch = k8s.pods()
        .inNamespace(namespace)
        .withName(podName)
        .inContainer(k8sProps.container())
        .redirectingInput()
        .writingOutput(out)
        .writingError(err)
        .exec(WRAPPER)) {
      // stdin stays open for the call: closing the watch on timeout or interrupt closes it and kills the command
      var stdin = watch.getInput();
      stdin.write(payload);
      stdin.write('\n');
      stdin.flush();
      var exit = watch.exitCode().get(spec.timeoutMillis(), TimeUnit.MILLISECONDS);
      return switch (exit) {
        case Integer code -> ExecResult.completed(code, out.text(), err.text());
        case null -> ExecResult.launchFailed("sandbox exec closed without an exit code");
      };
    } catch (TimeoutException _) {
      return ExecResult.timedOut(out.text(), err.text());
    } catch (InterruptedException _) {
      return ExecResult.interrupted("", "interrupted");
    } catch (ExecutionException e) {
      var cause = e.getCause();
      var msg = Objects.toString(cause != null ? cause.getMessage() : e.getMessage(), "sandbox exec failed");
      return ExecResult.launchFailed(msg);
    } catch (KubernetesClientException | IOException e) {
      return ExecResult.launchFailed(Objects.toString(e.getMessage(), "sandbox exec failed"));
    }
  }

  /// Build and serialise the stdin JSON request for the wrapper.
  private byte[] mkPayload(ExecSpec spec, String token) {
    // spec env, then agent env and secrets, then RPC vars last so a secret of the same name cannot replace them
    var mergedEnv = new LinkedHashMap<String, String>(spec.env());
    mergedEnv.putAll(this.env);
    mergedEnv.put("JRPC_URL", rpcUrl);
    mergedEnv.put("JRPC_TOKEN", token);
    var req = new SandboxExecReq(spec.command(), root.toString(), scratch.toString(), READ_ONLY_DIRS, mergedEnv);
    return json.writeValueAsBytes(req);
  }

  /// JSON payload written to the wrapper's stdin.
  ///
  /// @param command Shell command passed to `/bin/bash -c`.
  /// @param cwd Run workspace root, bind-mounted read-write at the same path.
  /// @param scratch Run scratch dir, bind-mounted as `/tmp`.
  /// @param roDirs Workspace subdirectories re-mounted read-only over `cwd`.
  /// @param env Layered env vars (container image vars stay untouched by the wrapper).
  record SandboxExecReq(
      String command,
      String cwd,
      String scratch,
      List<String> roDirs,
      Map<String, String> env) {
  }
}
