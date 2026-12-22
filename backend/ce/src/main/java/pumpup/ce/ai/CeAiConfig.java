package pumpup.ce.ai;

import module java.base;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.observation.ChatModelObservationConvention;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.responses.OpenAiResponsesChatModel;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.retry.RetryUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.retry.RetryTemplate;

import pumpup.infra.ai.AiModelProvider;
import pumpup.infra.ai.GeminiModelProvider;
import pumpup.infra.ai.OpenAiChatModelProvider;
import pumpup.infra.ai.OpenAiResponsesModelProvider;
import pumpup.infra.ai.PUGoogleGenAiChatModel;
import pumpup.infra.config.properties.LlmProps;

/// CE BYO-LLM wiring: builds [OpenAiResponsesChatModel] (default OpenAI/DeepSeek/OpenRouter),
/// [OpenAiChatModel] (Chat Completions fallback for Ollama/vLLM), or [PUGoogleGenAiChatModel] (Gemini Developer API).
@Configuration(proxyBeanMethods = false)
@Lazy
public class CeAiConfig {

  private static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
  private static final Duration MODEL_TIMEOUT = Duration.ofMinutes(4);

  /// Active [ChatModel] selected by `app.llm.provider` (`OPENAI`, `OPENAI_CHAT`, or `GEMINI`).
  @Bean
  public ChatModel chatModel(LlmProps llmProps, ToolCallingManager toolCallingManager,
      ObjectProvider<RetryTemplate> retryTemplate, ObjectProvider<ObservationRegistry> observationRegistry,
      ObjectProvider<ChatModelObservationConvention> observationConvention) {
    var retry = retryTemplate.getIfUnique(() -> RetryUtils.DEFAULT_RETRY_TEMPLATE);
    var observations = observationRegistry.getIfUnique(() -> ObservationRegistry.NOOP);
    return switch (llmProps.provider()) {
      case OPENAI -> mkOpenAiResponsesChatModel(llmProps, toolCallingManager, observations, observationConvention);
      case OPENAI_CHAT -> mkOpenAiChatModel(llmProps, toolCallingManager, observations, observationConvention);
      case GEMINI -> mkGeminiChatModel(llmProps, toolCallingManager, retry, observations, observationConvention);
      case VERTEX -> throw new IllegalStateException(
          "app.llm.provider=vertex is cloud-only; use 'openai', 'openai-chat', or 'gemini' in CE");
    };
  }

  /// OpenAI Responses API [OpenAiResponsesChatModel] for OpenAI, DeepSeek, and OpenRouter.
  private OpenAiResponsesChatModel mkOpenAiResponsesChatModel(LlmProps llmProps, ToolCallingManager toolCallingManager,
      ObservationRegistry observations, ObjectProvider<ChatModelObservationConvention> observationConvention) {
    var defaultOptions = OpenAiResponsesChatOptions.builder()
        .baseUrl(resolveBaseUrl(llmProps))
        .apiKey(resolveApiKey(llmProps))
        .model(llmProps.model())
        .timeout(MODEL_TIMEOUT)
        .build();
    var chatModel = OpenAiResponsesChatModel.builder()
        .options(defaultOptions)
        .toolCallingManager(toolCallingManager)
        .observationRegistry(observations)
        .build();
    observationConvention.ifAvailable(chatModel::setObservationConvention);
    return chatModel;
  }

  /// OpenAI Chat Completions [OpenAiChatModel] fallback; allows a blank API key for local Ollama endpoints.
  private OpenAiChatModel mkOpenAiChatModel(LlmProps llmProps, ToolCallingManager toolCallingManager,
      ObservationRegistry observations, ObjectProvider<ChatModelObservationConvention> observationConvention) {
    var defaultOptions = OpenAiChatOptions.builder()
        .baseUrl(resolveBaseUrl(llmProps))
        .apiKey(resolveApiKey(llmProps))
        .model(llmProps.model())
        .timeout(MODEL_TIMEOUT)
        .build();
    var chatModel = OpenAiChatModel.builder()
        .options(defaultOptions)
        .toolCallingManager(toolCallingManager)
        .observationRegistry(observations)
        .build();
    observationConvention.ifAvailable(chatModel::setObservationConvention);
    return chatModel;
  }

  /// Defaults a null or blank `baseUrl` to OpenAI's public API root.
  private static String resolveBaseUrl(LlmProps llmProps) {
    return switch (llmProps.baseUrl()) {
      case String s when !s.isBlank() -> s;
      case null, default -> DEFAULT_OPENAI_BASE_URL;
    };
  }

  /// Maps a null or blank `apiKey` to `""`, which disables the Authorization header for local servers (e.g. Ollama).
  private static String resolveApiKey(LlmProps llmProps) {
    return switch (llmProps.apiKey()) {
      case String s when !s.isBlank() -> s;
      case null, default -> "";
    };
  }

  /// Google AI Developer API [PUGoogleGenAiChatModel] (`vertexAI(false)`, no GCP credentials).
  private PUGoogleGenAiChatModel mkGeminiChatModel(LlmProps llmProps, ToolCallingManager toolCallingManager,
      RetryTemplate retry, ObservationRegistry observations,
      ObjectProvider<ChatModelObservationConvention> observationConvention) {
    var apiKey = llmProps.apiKey();
    if (apiKey == null || apiKey.isBlank())
      throw new IllegalStateException("app.llm.api-key is required when app.llm.provider=gemini");
    // GenAI SDK 2.x defaults Developer API clients to v1, which rejects tool calling and preview models
    var client = Client.builder()
        .apiKey(apiKey)
        .vertexAI(false)
        .httpOptions(HttpOptions.builder()
            .apiVersion("v1beta")
            .timeout((int) MODEL_TIMEOUT.toMillis())
            .build())
        .build();
    var defaultOptions = GoogleGenAiChatOptions.builder()
        .model(llmProps.model())
        .build();
    var chatModel = new PUGoogleGenAiChatModel(client, defaultOptions, toolCallingManager, retry, observations);
    observationConvention.ifAvailable(chatModel::setObservationConvention);
    return chatModel;
  }

  /// Provider-specific options and tool-wrapping seam matching `app.llm.provider`.
  @Bean
  public AiModelProvider aiModelProvider(LlmProps llmProps) {
    return switch (llmProps.provider()) {
      case OPENAI -> new OpenAiResponsesModelProvider(llmProps.summaryModel());
      case OPENAI_CHAT -> new OpenAiChatModelProvider(llmProps.summaryModel());
      case GEMINI -> new GeminiModelProvider(llmProps.summaryModel());
      case VERTEX -> throw new IllegalStateException(
          "app.llm.provider=vertex is cloud-only; use 'openai', 'openai-chat', or 'gemini' in CE");
    };
  }
}
