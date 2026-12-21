package pumpup.infra.ai;

import module java.base;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.core.Ordered;

/// Fails a model round that left no usable answer (cut at the output cap, an unparsable tool call, any other abnormal
/// finish) before the session stores it; a safety or policy block passes through.
public final class FailedFinishAdvisor implements CallAdvisor {

  @Override
  public String getName() {
    return "failedFinish";
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1200;
  }

  /// Throws a [FailedFinishException] when the round ended in the `TRUNCATED` or `OTHER` finish category.
  @Override
  public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    var response = chain.nextCall(request);
    if (response.chatResponse() instanceof ChatResponse cr && cr.getResult() instanceof Generation g)
      switch (g.getMetadata().getFinishReasonCategory()) {
        // MAX_TOKENS, MALFORMED_FUNCTION_CALL, MALFORMED_RESPONSE and any reason Gemini adds later
        case TRUNCATED, OTHER -> {
          var finish = g.getMetadata().getFinishReason();
          var message = g.getOutput().getMetadata().getOrDefault(AiModelProvider.FINISH_MESSAGE, "");
          // the complete calls only: Gemini drops the one the cap cut off
          var tools = g.getOutput().getToolCalls().stream().map(AssistantMessage.ToolCall::name).distinct().toList();
          var failure = new FailedReply(String.valueOf(finish), String.valueOf(message), tools);
          // thrown before the session's after(), so a retry starts without the round
          throw new FailedFinishException(failure);
        }
        case COMPLETED, TOOL_CALL, FILTERED, UNSPECIFIED -> {
        }
      }
    return response;
  }

  /// A model reply that ended without a usable answer, for the retry to tell the model about.
  ///
  /// @param finish Gemini's finish reason, such as `MAX_TOKENS`
  /// @param message Gemini's finish message; blank when it gave none
  /// @param tools The tools of the reply's complete calls, each once, in reply order
  public record FailedReply(String finish, String message, List<String> tools) {
  }

  /// Thrown for a reply that ended without a usable answer, before the session stores it.
  public static final class FailedFinishException extends IllegalStateException {

    private final FailedReply failure;

    /// The exception for `failure`, its message naming the finish reason and message.
    public FailedFinishException(FailedReply failure) {
      super("Assistant stopped with %s: %s".formatted(failure.finish(), failure.message()));
      this.failure = failure;
    }

    public FailedReply failure() {
      return failure;
    }
  }
}
