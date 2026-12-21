package pumpup.core.agent.sandbox;

import module java.base;
import lombok.SneakyThrows;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.async.ResultCallback;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.LogConfig;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.Volume;
import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecResult;
import org.springaicommunity.agent.common.exec.ExecSpec;

import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.properties.AgentProps;

import static pumpup.core.agent.sandbox.RunWorkspaceService.READ_ONLY_DIRS;

/// The `Bash` tool's Docker [RunExecBackend]: one throwaway container of the sandbox image per call, the run's
/// workspace mounted at the same path it has here. Sync only — background shells are refused.
public final class DockerRunExecBackend extends RunExecBackend {

  /// Boot-unique: a replayed call after a JVM restart must not collide with an orphan the old JVM left running.
  private static final String BOOT = Long.toHexString(System.currentTimeMillis());
  private static final AtomicInteger SEQ = new AtomicInteger();

  private final DockerClient docker;
  private final AgentProps.Sandbox props;
  /// The image's own env var names, which `env` never overrides.
  private final Set<String> imageEnvNames;

  public DockerRunExecBackend(DockerClient docker, Semaphore permits, AgentProps.Sandbox props,
      AnalyticsService analytics, MeterRegistry meters, ObjectId runId, ObjectId agentId, ObjectId projectId,
      PUPrincipal owner, Path root, Path scratch, Map<String, String> env, Set<String> imageEnvNames,
      SandboxGrants grants, String rpcUrl) {
    super(permits, analytics, meters, runId, agentId, projectId, owner, root, scratch, env, grants, rpcUrl);
    this.docker = docker;
    this.props = props;
    this.imageEnvNames = imageEnvNames;
  }

  /// One INFO line per call is the only record of the image a run executed under — see the note on `Run`.
  @Override
  protected String target() {
    return "image=%s".formatted(props.image());
  }

  /// Create, run and remove the container that holds `token`.
  @Override
  protected ExecResult execWithToken(ExecSpec spec, String token) {
    var name = "pu-sandbox-%s-%s-%d".formatted(runId, BOOT, SEQ.incrementAndGet());
    String id;
    try {
      id = mkCreateCmd(name, spec, token).exec().getId();
    } catch (DockerException e) {
      return ExecResult.launchFailed(e.getMessage());
    }
    try {
      return runStarted(id, spec);
    } catch (InterruptedException _) {
      // loop shutdown: the result is going nowhere, so no output; the flag is clear for the removal below
      return ExecResult.interrupted("", "interrupted");
    } finally {
      // no auto-remove: the container outlives its exit, so the logs read below never races the daemon
      docker.removeContainerCmd(id).withForce(true).exec();
    }
  }

  /// Start, wait to exit or the spec's timeout, then read the container's log — complete either way, since
  /// a stopped container's log is whole and a running one's is what it has written so far.
  private ExecResult runStarted(String id, ExecSpec spec) throws InterruptedException {
    try {
      docker.startContainerCmd(id).exec();
    } catch (DockerException e) {
      return ExecResult.launchFailed(e.getMessage());
    }
    // after the start, never before: `wait` resolves on not-running, which a merely created container already is
    var stopped = docker.waitContainerCmd(id).exec(new WaitContainerResultCallback());
    var exited = stopped.awaitCompletion(spec.timeoutMillis(), TimeUnit.MILLISECONDS);
    var logs = docker.logContainerCmd(id).withStdOut(true).withStdErr(true).exec(new LogSink());
    logs.awaitCompletion();
    return switch (exited) {
      case true -> ExecResult.completed(stopped.awaitStatusCode(), logs.out(), logs.err());
      case false -> ExecResult.timedOut(logs.out(), logs.err());
    };
  }

  /// The container spec for one call — the `HostConfig` half is the sandbox's whole confinement story.
  @SneakyThrows
  private CreateContainerCmd mkCreateCmd(String name, ExecSpec spec, String token) {
    // the workspace at the same path inside and out; the input dirs re-mounted read-only over it; /tmp the scratch dir
    var binds = new ArrayList<Bind>();
    binds.add(new Bind(scratch.toString(), new Volume("/tmp")));
    binds.add(new Bind(root.toString(), new Volume(root.toString())));
    for (var dir : READ_ONLY_DIRS) {
      var path = root.resolve(dir).toString();
      binds.add(new Bind(path, new Volume(path), AccessMode.ro));
    }
    var host = HostConfig.newHostConfig()
        // with `runsc`: syscalls stop at gVisor's user-space kernel, the caps below are then defence in depth
        .withRuntime(props.runtime())
        // cgroup caps — everything shares the VM kernel
        .withMemory(props.memory().toBytes())
        .withNanoCPUs((long) (props.cpus() * 1e9))
        .withPidsLimit((long) props.pids())
        // disk: both dirs are under the run's own project quota, so no per-file cap here
        // unprivileged: no capabilities, no setuid escalation, immutable rootfs — the binds are the only writable paths
        .withCapDrop(Capability.ALL)
        .withSecurityOpts(List.of("no-new-privileges"))
        .withReadonlyRootfs(true)
        .withInit(true)
        // bridge network — egress filtering (metadata server, internal ranges) is the host's job (DOCKER-USER chain)
        .withNetworkMode("bridge")
        // the host's bridge address, where the sandbox RPC port listens: one name on Docker Desktop and Linux
        .withExtraHosts("host.docker.internal:host-gateway")
        // the daemon default is `none` (the backend logs to journald); the output is read back from this log
        .withLogConfig(new LogConfig(LogConfig.LoggingType.LOCAL))
        .withBinds(binds);
    // the workspace owner's uid (the JVM's), so files flow both ways without a chown
    var uid = Files.getAttribute(root, "unix:uid");
    var gid = Files.getAttribute(root, "unix:gid");
    // determinism env, then the spec's own, then the agent's and secrets — minus any name the image sets
    var env = new ArrayList<>(List.of("TZ=UTC", "LANG=C.UTF-8"));
    spec.env().forEach((k, v) -> env.add("%s=%s".formatted(k, v)));
    this.env.forEach((k, v) -> {
      if (!imageEnvNames.contains(k))
        env.add("%s=%s".formatted(k, v));
    });
    // last, so a secret of the same name cannot replace them
    env.add("JRPC_URL=%s".formatted(rpcUrl));
    env.add("JRPC_TOKEN=%s".formatted(token));
    // create never pulls: a host that has not pre-pulled the image fails here, it does not fetch one
    return docker.createContainerCmd(props.image())
        .withName(name)
        .withHostConfig(host)
        .withUser("%s:%s".formatted(uid, gid))
        .withWorkingDir(root.toString())
        .withEnv(env)
        .withCmd("bash", "-c", spec.command());
  }

  /// One call's captured output: the daemon's multiplexed log split back apart, each side kept to
  /// [#MAX_CAPTURE] bytes and decoded once, so a character split across frames survives.
  private static final class LogSink extends ResultCallback.Adapter<Frame> {

    private final BoundedOutputStream out = new BoundedOutputStream();
    private final BoundedOutputStream err = new BoundedOutputStream();

    /// Frames arrive on the client's stream thread; `awaitCompletion` publishes them to the reader.
    @Override
    public void onNext(Frame frame) {
      // no TTY, so every frame is tagged: anything not stderr is the command's stdout
      var target = frame.getStreamType() == StreamType.STDERR ? err : out;
      var bytes = frame.getPayload();
      target.write(bytes, 0, bytes.length);
    }

    String out() {
      return out.text();
    }

    String err() {
      return err.text();
    }
  }
}
