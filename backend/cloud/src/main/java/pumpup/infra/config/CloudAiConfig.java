package pumpup.infra.config;

import module java.base;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.observation.ChatModelObservationConvention;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.embedding.GoogleGenAiEmbeddingConnectionDetails;
import org.springframework.ai.model.google.genai.autoconfigure.chat.GoogleGenAiChatProperties;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.retry.RetryTemplate;

import pumpup.infra.ai.AiModelProvider;
import pumpup.infra.ai.GeminiModelProvider;
import pumpup.infra.ai.PUGoogleGenAiChatModel;
import pumpup.infra.config.GCPConfig.GCPInfo;
import pumpup.infra.config.properties.LlmProps;

/// Cloud Vertex/GenAI wiring: Google GenAI client, [PUGoogleGenAiChatModel], embeddings, and [AiModelProvider].
@Configuration(proxyBeanMethods = false)
@Lazy
public class CloudAiConfig {

  /// Gemini 3.x is served from Vertex's global/multi-region endpoints only — `us-central1` 404s on those ids.
  static final String GENAI_LOCATION = "us";

  /// Create custom `GenAI` client on the Spring Cloud GCP credentials — the local service account, ADC in GCP.
  @Bean
  public Client googleGenAiClient(GCPInfo gcpInfo) {
    var clientBuilder = Client.builder();
    clientBuilder.project(gcpInfo.projectId())
        .location(GENAI_LOCATION)
        .vertexAI(true)
        .credentials((GoogleCredentials) gcpInfo.credentials())
        // genai has no HTTP timeout by default; bound one model round so a hung call can't pin a run loop
        .httpOptions(HttpOptions.builder().timeout(240_000).build());
    return clientBuilder.build();
  }

  /// Our [PUGoogleGenAiChatModel] in place of Spring AI's auto-configured one, built as that one is.
  @Bean
  public GoogleGenAiChatModel googleGenAiChatModel(Client googleGenAiClient, GoogleGenAiChatProperties chatProperties,
      ToolCallingManager toolCallingManager, ObjectProvider<RetryTemplate> retryTemplate,
      ObjectProvider<ObservationRegistry> observationRegistry,
      ObjectProvider<ChatModelObservationConvention> observationConvention) {
    var chatModel = new PUGoogleGenAiChatModel(googleGenAiClient, chatProperties.toOptions(), toolCallingManager,
        retryTemplate.getIfUnique(() -> RetryUtils.DEFAULT_RETRY_TEMPLATE),
        observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP));
    observationConvention.ifAvailable(chatModel::setObservationConvention);
    return chatModel;
  }

  /// Embeddings reuse our system-credential `Client`, overriding Spring AI's default connection bean
  /// — which fail-fasts on the unset `spring.ai.google.genai.embedding.project-id` in Cloud.
  @Bean
  public GoogleGenAiEmbeddingConnectionDetails googleGenAiEmbeddingConnectionDetails(GCPInfo gcpInfo, Client client) {
    return GoogleGenAiEmbeddingConnectionDetails.builder()
        .projectId(gcpInfo.projectId())
        .location(GENAI_LOCATION)
        .genAiClient(client)
        .build();
  }

  /// Vertex Gemini [AiModelProvider] supplying Gemini options, `$defs`-safe tool wrappers, and 4xx error detection.
  @Bean
  public AiModelProvider aiModelProvider(LlmProps llmProps) {
    return new GeminiModelProvider(llmProps.summaryModel());
  }

  /// The `Bash` tool's Kubernetes API client, shared by every run's [pumpup.core.agent.sandbox.K8sRunExecBackend].
  /// Uses in-cluster service-account credentials on GKE, or `~/.kube/config` locally.
  @Bean
  @ConditionalOnProperty(name = "app.agent.sandbox.backend", havingValue = "k8s")
  public KubernetesClient kubernetesClient() {
    return new KubernetesClientBuilder().build();
  }
}
