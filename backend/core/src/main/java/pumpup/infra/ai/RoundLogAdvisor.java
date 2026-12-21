package pumpup.infra.ai;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.session.advisor.SessionMemoryAdvisor;
import org.springframework.core.Ordered;

import pumpup.common.Utils;

/// Innermost (past FailedFinishAdvisor), so it sees every model round, a failed one included. Log-only
/// stub for pumpupai/monorepo#120.
@Slf4j
public final class RoundLogAdvisor implements CallAdvisor {

  @Override
  public String getName() {
    return "roundLog";
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 1300;
  }

  /// Time one model round and log its usage. Nothing is serialised — `DefaultUsage.nativeUsage` isn't Jackson-safe.
  @Override
  public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    var timed = Utils.timed(() -> chain.nextCall(request));
    var response = timed.first();
    var ms = timed.second().toMillis();
    var session = request.context().get(SessionMemoryAdvisor.SESSION_ID_CONTEXT_KEY);
    switch (response.chatResponse()) {
      case null -> log.info("agent round session={} ms={} no chat response", session, ms);
      case ChatResponse cr -> {
        var meta = cr.getMetadata();
        var usage = meta.getUsage();
        var results = cr.getResults();
        var finish = results.isEmpty() ? "-" : results.getFirst().getMetadata().getFinishReason();
        var toolCalls = results.stream().mapToInt(g -> g.getOutput().getToolCalls().size()).sum();
        // GoogleGenAiUsage#toString carries cached-content + thinking token counts — the cache-hit signal
        log.info("agent round session={} model={} ms={} finish={} toolCalls={} usage={}",
            session, meta.getModel(), ms, finish, toolCalls, usage);
      }
    }
    return response;
  }
}
