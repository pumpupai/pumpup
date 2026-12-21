package pumpup.infra.config.properties;

import jakarta.validation.constraints.NotBlank;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// `app.agent.sandbox.k8s` — pod-exec coordinates for `pumpup.core.agent.sandbox.K8sRunExecBackend`.
///
/// @param namespace Pod namespace, populated from the Downward API (`K8S_POD_NAMESPACE`).
/// @param podName Pod name, populated from the Downward API (`K8S_POD_NAME`).
/// @param container Sandbox container name inside the pod.
@Validated
@ConfigurationProperties(prefix = "app.agent.sandbox.k8s")
public record K8sSandboxProps(
    @Nullable String namespace,
    @Nullable String podName,
    @NotBlank String container) {
}
