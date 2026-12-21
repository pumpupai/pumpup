package pumpup.core.agent.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.springaicommunity.agent.common.exec.ExecBackend;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import pumpup.external.AnalyticsService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.SandboxConnector;
import pumpup.infra.config.properties.K8sSandboxProps;

/// Builds [K8sRunExecBackend] instances for each agent turn when `app.agent.sandbox.backend` is `k8s`.
@Service
@ConditionalOnProperty(name = "app.agent.sandbox.backend", havingValue = "k8s")
@RequiredArgsConstructor
class K8sSandboxExecFactory implements SandboxExecFactory {

  /// `@Lazy`: the K8s API client is agent-only, so it stays off the boot path like the Docker client.
  @Lazy
  private final KubernetesClient k8s;
  private final ObjectMapper json;
  private final Semaphore sandboxPermits;
  private final K8sSandboxProps props;
  private final AnalyticsService analytics;
  private final MeterRegistry meters;
  private final SandboxGrants sandboxGrants;
  private final SandboxConnector sandboxConnector;

  @Override
  public ExecBackend mkBackend(ObjectId runId, ObjectId agentId, ObjectId projectId, PUPrincipal owner,
      Path root, Path scratch, Map<String, String> env) {
    return new K8sRunExecBackend(k8s, json, sandboxPermits, props, analytics, meters, runId, agentId,
        projectId, owner, root, scratch, env, sandboxGrants, sandboxConnector.url());
  }
}
