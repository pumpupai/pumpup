package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.infra.auth.ProjectAccess;
import pumpup.core.assistant.AssistantService;
import pumpup.core.assistant.AssistantService.ChatLine;
import pumpup.io.rpc.dto.AssistantDto.ChatHistory;
import pumpup.io.rpc.dto.AssistantDto.ChatHistoryInput;
import pumpup.io.rpc.dto.AssistantDto.AssistantSendInput;
import pumpup.io.rpc.dto.CommonDto.Unit;
import com.pumpup.jrpc.api.EventEmitter;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;
import com.pumpup.jrpc.api.Subscription;

/// `assistant.*` procedures — the chat the project's members share.
@Service
@RpcEndpoint(prefix = "assistant", surface = "spa")
@RequiredArgsConstructor
public class AssistantEndpoint implements RpcBean {

  private final AssistantService chatService;
  private final ProjectAccess projectAccess;

  /// `assistant.send` — one turn on a message and its files: a line per tool call, then `Replied`, `Stopped` or
  /// `Failed`, which ends the stream.
  /// Subscription, member-gated; `Failed` while another turn runs on the project.
  @Subscription
  public void send(AssistantSendInput in, EventEmitter<ChatLine> emit) throws InterruptedException {
    // the turn runs on its own thread; the runtime's reconnect sends the same turn id and attaches again
    chatService.streamTurn(in.projectId(), in.turnId(), in.text(), in.files(), emit::send);
  }

  /// `assistant.stop` — stop the project's running turn, whose stream ends with `Stopped`. Mutation, member-gated.
  @Mutation
  public Unit stop(ChatHistoryInput in) {
    projectAccess.requireMember(in.projectId());
    chatService.stop(in.projectId());
    return new Unit();
  }

  /// `assistant.history` — the project's chat so far. Query, member-gated.
  @Query
  public ChatHistory history(ChatHistoryInput in) {
    var lines = chatService.history(in.projectId());
    var runningTurnId = chatService.findRunningTurnId(in.projectId());
    return new ChatHistory(lines, runningTurnId);
  }
}
