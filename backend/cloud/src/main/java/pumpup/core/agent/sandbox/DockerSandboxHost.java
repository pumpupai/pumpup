package pumpup.core.agent.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Volume;
import org.bson.types.ObjectId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import pumpup.infra.config.properties.AgentProps;

/// Runs the root-only steps (`chattr`, `setquota`) as a privileged one-shot container of the sandbox image, with the
/// two base dirs bound at `/work` and `/scratch`; the JVM has only the daemon socket.
@Service
@ConditionalOnProperty(name = "app.agent.sandbox.host", havingValue = "docker")
@RequiredArgsConstructor
class DockerSandboxHost implements SandboxHost {

  private final DockerClient docker;
  private final AgentProps props;

  @Override
  @SneakyThrows
  public void prepareRun(ObjectId runId, Path root, Path scratch) {
    // the JVM creates the dirs (so it owns them) before the tag: a project id is inherited from the parent at
    // creation, so anything created before the tag would stay at project 0, uncounted
    Files.createDirectories(root);
    Files.createDirectories(scratch);
    var sandbox = props.sandbox();
    // never 0 (untagged) or 1; a collision means two runs share a budget, which is harmless
    var id = Math.floorMod(runId.hashCode(), Integer.MAX_VALUE - 1) + 2;
    // setquota: soft/hard blocks (1K units), soft/hard inodes, against the mount point — the quota is per filesystem
    run("""
        chattr +P -p "$1" "/work/$2" "/scratch/$3" \
        && setquota -P "$1" 0 "$4" 0 "$5" /work \
        && setquota -P "$1" 0 "$6" 0 "$7" /scratch""",
        id, root.getFileName(), scratch.getFileName(),
        sandbox.workspaceQuota().toKilobytes(), sandbox.workspaceInodes(),
        sandbox.scratchQuota().toKilobytes(), sandbox.scratchInodes());
  }

  @Override
  public void removeRun(Path root, Path scratch) {
    run("rm -rf \"/work/$1\" \"/scratch/$2\"", root.getFileName(), scratch.getFileName());
  }

  /// `sh -c <script>` with `args` as its positional parameters: the script is a literal, the values never touch it.
  private void run(String script, Object... args) {
    var sandbox = props.sandbox();
    var binds = List.of(
        new Bind(sandbox.workspacePath(), new Volume("/work")),
        new Bind(sandbox.scratchPath(), new Volume("/scratch")));
    var host = HostConfig.newHostConfig().withPrivileged(true).withBinds(binds);
    var cmd = new ArrayList<>(List.of("sh", "-c", script, "_"));
    Arrays.stream(args).map(Object::toString).forEach(cmd::add);
    var container = docker.createContainerCmd(sandbox.image())
        .withHostConfig(host)
        .withCmd(cmd)
        .exec()
        .getId();
    try {
      docker.startContainerCmd(container).exec();
      var exit = docker.waitContainerCmd(container).exec(new WaitContainerResultCallback()).awaitStatusCode();
      if (exit != 0)
        throw new IllegalStateException("sandbox host helper exited %d: %s".formatted(exit, script));
    } finally {
      docker.removeContainerCmd(container).withForce(true).exec();
    }
  }
}
