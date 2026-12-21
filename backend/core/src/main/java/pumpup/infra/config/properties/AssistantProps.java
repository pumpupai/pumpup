package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// The assistant (`app.assistant`). Auto-bound via the `pumpup.infra.config` scan.
///
/// @param model Gemini model id, passed as a string (newer ids than `GoogleGenAiChatModel.ChatModel` knows).
/// @param thinkingLevel Gemini thinking level for every chat turn.
/// @param maxOutputTokens Output cap per model call, thinking included; a call that hits it fails the turn.
/// @param compactAtTokens Estimated tokens of the active transcript, attachments included, that start a compaction.
/// @param keepEvents The newest events that stay active after a compaction; older ones are summarised.
/// @param docsIndexUrl The Pump Up docs' `llms.txt`, listed in the chat's prompt (read through `ReadUrl`).
@Validated
@ConfigurationProperties(prefix = "app.assistant")
public record AssistantProps(
    @NotBlank String model,
    @NotBlank String thinkingLevel,
    @Positive int maxOutputTokens,
    @Positive int compactAtTokens,
    @Positive int keepEvents,
    @NotBlank String docsIndexUrl) {
}
