package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Shared BYO-LLM settings (`app.llm`). Auto-bound via the `pumpup.infra.config` scan.
///
/// @param provider Active LLM provider (`VERTEX` in cloud; `OPENAI`, `OPENAI_CHAT`, or `GEMINI` for BYO-LLM).
/// @param apiKey Provider API key (optional for local Ollama or Vertex ADC).
/// @param baseUrl OpenAI-compatible API base URL (OpenAI, DeepSeek, OpenRouter, Ollama).
/// @param model Default model id; OSS derives `app.agent.model`, `app.assistant.model`, and `summaryModel` from it.
/// @param summaryModel Lightweight model id for structured output, summaries, compaction, and `WebFetch`.
@Validated
@ConfigurationProperties(prefix = "app.llm")
public record LlmProps(
    @NotNull LlmProvider provider,
    @Nullable String apiKey,
    @Nullable String baseUrl,
    @NotBlank String model,
    @NotBlank String summaryModel) {

  /// Supported LLM providers for `app.llm.provider`.
  public enum LlmProvider {
    VERTEX,
    /// OpenAI Responses API (`/v1/responses`) — default for OpenAI, DeepSeek, and OpenRouter.
    OPENAI,
    /// OpenAI Chat Completions API (`/v1/chat/completions`) — fallback for Ollama, vLLM, and legacy servers.
    OPENAI_CHAT,
    GEMINI
  }
}
