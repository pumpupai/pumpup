package pumpup.io.rpc.dto;

import module java.base;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;

import pumpup.domain.common.Types.Attachment;
import pumpup.core.assistant.AssistantService.ChatLine;

/// DTOs for the `assistant.*` procedures — one message on a project's chat, and the chat so far.
public final class AssistantDto {
  private AssistantDto() {
  }

  /// Input for `assistant.send`: a member's message, the files sent with it, and the page's id for the turn, which a
  /// reconnect sends again.
  public record AssistantSendInput(@NotNull ObjectId projectId, @NotNull UUID turnId, @NotBlank String text,
      @NotNull List<@Valid Attachment> files) {
  }

  /// Input for a procedure on one project's chat: `assistant.history`, `assistant.stop`.
  public record ChatHistoryInput(@NotNull ObjectId projectId) {
  }

  /// Output of `assistant.history`.
  ///
  /// @param lines The chat's lines, oldest first.
  /// @param runningTurnId The turn running on the project, which the page follows; null when idle.
  public record ChatHistory(List<ChatLine> lines, @Nullable UUID runningTurnId) {
  }
}
