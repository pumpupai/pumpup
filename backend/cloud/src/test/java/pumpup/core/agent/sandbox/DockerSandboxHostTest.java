package pumpup.core.agent.sandbox;

import module java.base;

import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.assertFalse;

/// The helper container's `removeRun`, against the local sandbox image (`mise run //:build-local-sandbox`; CI builds
/// it per run). Needs a live Docker daemon and the image present.
class DockerSandboxHostTest {

  /// `removeRun` deletes a run's workspace and scratch dirs through the bound bases. Only plain dirs: project quotas
  /// and root ignoring a sandbox-set mode are Cloud-only (OrbStack applies the Mac user's modes), so verified in Cloud.
  @Test
  void removeRunDeletesBothDirs() throws IOException {
    // under target/, off the system /tmp; real paths, because the daemon resolves the bind sources itself
    var base = Files.createDirectories(Path.of("target", "sandbox-test"));
    var tmp = Files.createTempDirectory(base, "junit-").toRealPath();
    var root = Files.createDirectories(tmp.resolve("ws"));
    var scratch = Files.createDirectories(tmp.resolve("scratch"));
    var runRoot = Files.createDirectories(root.resolve("run"));
    var runScratch = Files.createDirectories(scratch.resolve("run"));
    Files.writeString(Files.createDirectories(runRoot.resolve("out")).resolve("f"), "x");
    Files.writeString(runScratch.resolve("g"), "y");
    var config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
    var http = new ApacheDockerHttpClient.Builder()
        .dockerHost(config.getDockerHost())
        .sslConfig(config.getSSLConfig())
        .build();
    var docker = DockerClientImpl.getInstance(config, http);
    var sandbox = new AgentProps.Sandbox("docker", "pumpup-sandbox:local", DataSize.ofMegabytes(512), 1.0, 256,
        "runc", 1, root.toString(), scratch.toString(), DataSize.ofMegabytes(512), DataSize.ofGigabytes(1), 50_000,
        500_000, "host.docker.internal", 0);
    var agentProps = new AgentProps("m", "LOW", 16384, 30, 200_000, 100_000, "k", true, Duration.ofDays(7), sandbox);

    new DockerSandboxHost(docker, agentProps).removeRun(runRoot, runScratch);

    assertFalse(Files.exists(runRoot));
    assertFalse(Files.exists(runScratch));
  }
}
