package pumpup.core.agent.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import com.github.dockerjava.api.DockerClient;
import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecBackend;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.SandboxConnector;
import pumpup.infra.config.properties.AgentProps;

/// Builds [DockerRunExecBackend] instances for each agent turn; default when `app.agent.sandbox.backend` is `docker`.
@Service
@ConditionalOnProperty(name = "app.agent.sandbox.backend", havingValue = "docker", matchIfMissing = true)
@RequiredArgsConstructor
class DockerSandboxExecFactory implements SandboxExecFactory {

  /// `@Lazy`: the daemon connection is agent-only, so it stays off the boot path like the chat client.
  @Lazy
  private final DockerClient docker;
  private final Semaphore sandboxPermits;
  private final AgentProps props;
  private final AnalyticsService analytics;
  private final MeterRegistry meters;
  private final SandboxGrants sandboxGrants;
  private final SandboxConnector sandboxConnector;
  /// The sandbox image's own env var names, which a project or agent env value or a secret never overrides.
  private final LazyConstant<Set<String>> imageEnvNames = LazyConstant.of(this::loadImageEnvNames);

  @Override
  public ExecBackend mkBackend(ObjectId runId, ObjectId agentId, ObjectId projectId, PUPrincipal owner,
      Path root, Path scratch, Map<String, String> env) {
    return new DockerRunExecBackend(docker, sandboxPermits, props.sandbox(), analytics, meters, runId, agentId,
        projectId, owner, root, scratch, env, imageEnvNames.get(), sandboxGrants, sandboxConnector.url());
  }

  /// The env var names the sandbox image sets itself, read from the daemon once, on first use.
  private Set<String> loadImageEnvNames() {
    var image = docker.inspectImageCmd(props.sandbox().image()).exec();
    // every built image has a config; docker-java marks it nullable
    var config = Objects.requireNonNull(image.getConfig());
    return Arrays.stream(config.getEnv()).map(entry -> entry.split("=", 2)[0]).collect(Collectors.toUnmodifiableSet());
  }
}
