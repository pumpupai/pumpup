package pumpup.core.agent.advisors;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage.ToolResponse;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.core.Ordered;

import pumpup.core.agent.RunAgentService;
import pumpup.core.agent.tools.AgentPrompts;

/// Turns a `spring.ai.tools.limits` breach in a run into guidance for the model and flags it on the turn. Runs only:
/// the chats get Spring AI's breach text as is. Matches the breach text until spring-ai#7458.
@Slf4j
public final class ToolLimitAdvisor implements CallAdvisor {

  /// The start of the tool manager's breach text, per tool or in total (`ToolCallLimits`).
  private static final Pattern BREACH = Pattern.compile("^(Total tool|Tool) call limit \\(\\d+\\) exceeded");

  @Override
  public String getName() {
    return "toolLimit";
  }

  @Override
  public int getOrder() {
    // inside the tool loop (+300) and before the session (+1000), so the guidance is what gets persisted
    return Ordered.HIGHEST_PRECEDENCE + 350;
  }

  /// The request with each breach text followed by its guidance; a breach sets the turn's limit flag.
  @Override
  public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    var runId = String.valueOf(request.context().get(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY));
    // RunAgentService sets the flag on every call
    var limitHit = (AtomicBoolean) request.context().get(RunAgentService.CTX_LIMIT_HIT);
    final var messages1 = request.prompt().getInstructions().stream().map(m -> switch (m) {
      case ToolResponseMessage tool -> mkGuidedTool(tool, runId, limitHit);
      default -> m;
    }).toList();
    var prompt1 = request.prompt().mutate().messages(messages1).build();
    var request1 = request.mutate().prompt(prompt1).build();
    return chain.nextCall(request1);
  }

  /// The TOOL message with each breach response guided.
  private static ToolResponseMessage mkGuidedTool(ToolResponseMessage tool, String runId, AtomicBoolean limitHit) {
    final var responses1 = tool.getResponses().stream().map(r -> mkGuidedResponse(r, runId, limitHit)).toList();
    return ToolResponseMessage.builder().responses(responses1).metadata(tool.getMetadata()).build();
  }

  /// A breach sets `limitHit` and gains the guidance for its limit; any other result passes through.
  private static ToolResponse mkGuidedResponse(ToolResponse response, String runId, AtomicBoolean limitHit) {
    var text = response.responseData();
    return switch (BREACH.matcher(text).find()) {
      case false -> response;
      case true -> {
        // the loop re-sends earlier rounds unguided, so a breach logs and sets the flag again each later round
        log.warn("agent tool limit run={} {}", runId, text);
        limitHit.set(true);
        var guidance = text.startsWith("Total") ? AgentPrompts.LIMIT_TOTAL : AgentPrompts.LIMIT_PER_TOOL;
        yield new ToolResponse(response.id(), response.name(), "%s %s".formatted(text, guidance));
      }
    };
  }
}
