package pumpup.infra.ai;

import module java.base;

import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;

/// OpenAI Chat Completions (`/v1/chat/completions`) [AiModelProvider] fallback for Ollama, vLLM, and legacy servers.
///
/// @param summaryModel Lightweight model id for summaries, compaction, `WebFetch`, and structured defaults.
public record OpenAiChatModelProvider(String summaryModel) implements AiModelProvider {

  @Override
  public ChatOptions.Builder<?> turnOptions(String model, String thinkingLevel, int maxOutputTokens,
      boolean includeThoughts) {
    return OpenAiChatOptions.builder()
        .model(model)
        .maxTokens(maxOutputTokens);
  }

  @Override
  public ChatOptions.Builder<?> lightOptions() {
    return OpenAiChatOptions.builder().model(summaryModel);
  }

  @Override
  public ChatOptions.Builder<?> structuredOptions(String jsonSchema) {
    var format = ResponseFormat.builder()
        .type(ResponseFormat.Type.JSON_SCHEMA)
        .jsonSchema(jsonSchema)
        .strict(true)
        .build();
    return OpenAiChatOptions.builder().responseFormat(format);
  }

  @Override
  public ToolCallback[] wrapTools(ToolCallback... callbacks) {
    return callbacks;
  }

  @Override
  public boolean isProviderClientError(Throwable ex) {
    return ex instanceof OpenAIServiceException e
        && e.statusCode() >= 400
        && e.statusCode() < 500
        && e.statusCode() != 429;
  }
}
