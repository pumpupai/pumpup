package pumpup.infra.ai;

import module java.base;

import com.google.genai.errors.ClientException;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions.ToolChoice;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions.ToolChoice.Mode;
import org.springframework.ai.google.genai.common.GoogleGenAiThinkingLevel;
import org.springframework.ai.tool.ToolCallback;

/// Shared Gemini [AiModelProvider] for Vertex AI (cloud) and Google AI Developer API (OSS).
///
/// @param summaryModel Lightweight model id for summaries, compaction, `WebFetch`, and structured defaults.
public record GeminiModelProvider(String summaryModel) implements AiModelProvider {

  @Override
  public ChatOptions.Builder<?> turnOptions(String model, String thinkingLevel, int maxOutputTokens,
      boolean includeThoughts) {
    // not VALIDATED: its constrained decoding 400s the whole request on a deeply nested MCP schema (Notion)
    var toolChoice = ToolChoice.builder().mode(Mode.AUTO).build();
    var builder = GoogleGenAiChatOptions.builder()
        .model(model)
        .thinkingLevel(GoogleGenAiThinkingLevel.valueOf(thinkingLevel))
        .maxOutputTokens(maxOutputTokens)
        .toolChoice(toolChoice);
    // thought signatures ride the parts regardless; this adds the thought summaries the turn traces show
    if (includeThoughts)
      builder.includeThoughts(true);
    return builder;
  }

  @Override
  public ChatOptions.Builder<?> lightOptions() {
    return GoogleGenAiChatOptions.builder()
        .model(summaryModel)
        .thinkingLevel(GoogleGenAiThinkingLevel.LOW)
        .candidateCount(1);
  }

  @Override
  public ChatOptions.Builder<?> structuredOptions(String jsonSchema) {
    return GoogleGenAiChatOptions.builder()
        .responseMimeType("application/json")
        .responseSchema(jsonSchema);
  }

  @Override
  public ToolCallback[] wrapTools(ToolCallback... callbacks) {
    return GeminiSafeToolCallback.mkWrappedTools(callbacks);
  }

  @Override
  public boolean isProviderClientError(Throwable ex) {
    return ex instanceof ClientException c && c.code() != 429;
  }
}
