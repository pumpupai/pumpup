package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.infra.auth.ProjectAccess;
import pumpup.infra.auth.ProjectAccess.ProjectOf;
import pumpup.io.rpc.dto.RpcDtoMapper;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.AgentDto.AgentAttachFilesInput;
import pumpup.io.rpc.dto.AgentDto.AgentDetachFileInput;
import pumpup.io.rpc.dto.AgentDto.AgentDetail;
import pumpup.io.rpc.dto.AgentDto.AgentSetWebhookAuthInput;
import pumpup.io.rpc.dto.AgentDto.AgentSetWebhookEnabledInput;
import pumpup.io.rpc.dto.AgentDto.AgentUpdateInput;
import com.pumpup.jrpc.api.*;

/// `agents.*` procedures — agent discovery, rename, files, webhook and lifecycle for the SPA; the FE joins names onto
/// queue rows.
@Service
@RpcEndpoint(prefix = "agents", surface = "spa")
@RequiredArgsConstructor
public class AgentsEndpoint implements RpcBean {

  private final AgentRepository agentRepository;
  private final AgentService agentService;
  private final ProjectAccess projectAccess;
  private final RpcDtoMapper mapper;

  /// `agents.get` — one agent incl. its declared step graph. Query, member-gated.
  @Query
  public AgentDetail get(IdWrapper in) {
    projectAccess.requireMember(ProjectOf.AGENT, in.id());
    var agent = agentRepository.findByIdThrow(in.id());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.update` — rename; the assistant changes everything else.
  /// Mutation, owner-gated.
  @Mutation
  public AgentDetail update(AgentUpdateInput in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    var agent = agentService.updateAgent(in.id(), in.name(), null, List.of(), List.of());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.attachFiles` — claim uploads as agent context files. Mutation, owner-gated.
  @Mutation
  public AgentDetail attachFiles(AgentAttachFilesInput in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    var agent = agentService.attachFiles(in.id(), in.files());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.detachFile` — drop one context file; it re-orphans and the sweep deletes it.
  /// Mutation, owner-gated.
  @Mutation
  public AgentDetail detachFile(AgentDetachFileInput in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    var agent = agentService.detachFile(in.id(), in.uploadId());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.setWebhookAuth` — how a call to the webhook URL authenticates. Mutation, owner-gated.
  @Mutation
  public AgentDetail setWebhookAuth(AgentSetWebhookAuthInput in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    var agent = agentService.setWebhookAuth(in.id(), in.auth());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.setWebhookEnabled` — turn the webhook on with a new URL, or off. Mutation, owner-gated.
  @Mutation
  public AgentDetail setWebhookEnabled(AgentSetWebhookEnabledInput in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    var agent = agentService.setWebhookEnabled(in.id(), in.on());
    return mapper.toAgentDetail(agent);
  }

  /// `agents.delete` — hard delete, cascading the agent's runs and events.
  /// Mutation, owner-gated (the dispatcher invokes through the Spring proxy, so method security applies).
  @Mutation
  public IdWrapper delete(IdWrapper in) {
    projectAccess.requireOwner(ProjectOf.AGENT, in.id());
    agentService.deleteAgent(in.id());
    return in;
  }
}
