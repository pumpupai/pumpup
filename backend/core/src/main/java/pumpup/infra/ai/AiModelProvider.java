package pumpup.infra.ai;

import module java.base;

import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.tool.ToolCallback;

/// Provider-specific LLM configuration seam (Vertex Gemini in cloud, BYO-LLM in OSS).
public interface AiModelProvider {

  /// Metadata key carrying a model's abnormal finish reason message on the reply.
  String FINISH_MESSAGE = "finishMessage";

  /// Default options for interactive tool-using turns (hosted agent and project assistant).
  ChatOptions.Builder<?> turnOptions(String model, String thinkingLevel, int maxOutputTokens, boolean includeThoughts);

  /// Lightweight options for summaries, compaction, `WebFetch`, and structured-client defaults.
  ChatOptions.Builder<?> lightOptions();

  /// Per-request options constraining structured output to `jsonSchema`.
  ChatOptions.Builder<?> structuredOptions(String jsonSchema);

  /// Wrap tool callbacks for provider schema compatibility (e.g. Gemini `$defs` inlining).
  ToolCallback[] wrapTools(ToolCallback... callbacks);

  /// True when `ex` is a non-rate-limit 4xx provider error that indicates a client bug.
  boolean isProviderClientError(Throwable ex);
}
