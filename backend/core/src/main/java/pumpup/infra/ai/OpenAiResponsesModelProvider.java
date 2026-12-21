package pumpup.infra.ai;

import module java.base;

import com.openai.errors.OpenAIServiceException;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.responses.OpenAiResponsesChatOptions;
import org.springframework.ai.tool.ToolCallback;

/// OpenAI Responses API (`/v1/responses`) [AiModelProvider] for OpenAI, DeepSeek, and OpenRouter.
///
/// @param summaryModel Lightweight model id for summaries, compaction, `WebFetch`, and structured defaults.
public record OpenAiResponsesModelProvider(String summaryModel) implements AiModelProvider {

  @Override
  public ChatOptions.Builder<?> turnOptions(String model, String thinkingLevel, int maxOutputTokens,
      boolean includeThoughts) {
    return OpenAiResponsesChatOptions.builder()
        .model(model)
        .maxOutputTokens(maxOutputTokens)
        .reasoningEffort(thinkingLevel.toLowerCase(Locale.ROOT))
        .reasoningSummary(includeThoughts ? "auto" : null);
  }

  @Override
  public ChatOptions.Builder<?> lightOptions() {
    return OpenAiResponsesChatOptions.builder().model(summaryModel);
  }

  @Override
  public ChatOptions.Builder<?> structuredOptions(String jsonSchema) {
    var format = ResponseFormat.builder()
        .type(ResponseFormat.Type.JSON_SCHEMA)
        .jsonSchema(jsonSchema)
        .strict(true)
        .build();
    return OpenAiResponsesChatOptions.builder().responseFormat(format);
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
