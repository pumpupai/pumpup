package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.core.hitl.HumanInputService;
import pumpup.core.hitl.HitlQueryService;
import pumpup.infra.auth.ProjectAccess;
import pumpup.infra.auth.ProjectAccess.ProjectOf;
import pumpup.io.rpc.dto.RpcDtoMapper;
import pumpup.io.rpc.dto.HitlDto.DecideApprovalInput;
import pumpup.io.rpc.dto.HitlDto.DeclineElicitationInput;
import pumpup.io.rpc.dto.HitlDto.ProvideElicitationInput;
import pumpup.io.rpc.dto.HitlDto.RequestDetail;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import com.pumpup.jrpc.api.*;

/// `hitl.*` procedures — the human-decision write path and the per-request detail view.
@Service
@RpcEndpoint(prefix = "hitl", surface = "spa")
@RequiredArgsConstructor
public class HitlEndpoint implements RpcBean {

  private final HumanInputService humanInputService;
  private final HitlQueryService hitlQueryService;
  private final ProjectAccess projectAccess;
  private final RpcDtoMapper mapper;

  /// `hitl.decide` — record the human's approval decision. Mutation, member-gated.
  @Mutation
  public IdWrapper decide(DecideApprovalInput in, AuthContext auth) {
    projectAccess.requireMember(ProjectOf.EVENT, in.requestId());
    var deciderId = new ObjectId(auth.userId());
    var event = humanInputService.recordApprovalResponse(in.requestId(), in.outcome(), in.transitionsTo(), deciderId);
    return new IdWrapper(event.id());
  }

  /// `hitl.provide` — record the human's elicitation answers. Mutation, member-gated.
  @Mutation
  public IdWrapper provide(ProvideElicitationInput in, AuthContext auth) {
    projectAccess.requireMember(ProjectOf.EVENT, in.requestId());
    var deciderId = new ObjectId(auth.userId());
    var event = humanInputService.recordInfoResponse(in.requestId(), in.answers(), in.transitionsTo(), deciderId);
    return new IdWrapper(event.id());
  }

  /// `hitl.decline` — close an elicitation unanswered; the run goes on. Mutation, member-gated.
  @Mutation
  public IdWrapper decline(DeclineElicitationInput in, AuthContext auth) {
    projectAccess.requireMember(ProjectOf.EVENT, in.requestId());
    var deciderId = new ObjectId(auth.userId());
    var event = humanInputService.recordInfoDecline(in.requestId(), in.note(), deciderId);
    return new IdWrapper(event.id());
  }

  /// `hitl.requestDetail` — one request event with its typed payload + pending flag; feeds the
  /// decide/provide UI. Query, member-gated.
  @Query
  public RequestDetail requestDetail(IdWrapper in) {
    projectAccess.requireMember(ProjectOf.EVENT, in.id());
    var reqEvent = hitlQueryService.loadRequest(in.id());
    var pending = hitlQueryService.isPending(reqEvent);
    return mapper.toRequestDetail(reqEvent, pending);
  }
}
