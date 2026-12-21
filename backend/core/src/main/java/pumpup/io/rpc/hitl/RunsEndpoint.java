package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.core.hitl.EventIngestService;
import pumpup.core.hitl.HumanInputService;
import pumpup.core.hitl.HitlQueryService;
import pumpup.core.hitl.RunLoopService;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.HitlSearchService;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.infra.auth.ProjectAccess;
import pumpup.infra.auth.ProjectAccess.ProjectOf;
import pumpup.io.rpc.dto.RpcDtoMapper;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.AgentDto.RunCancelInput;
import pumpup.io.rpc.dto.AgentDto.RunCreateInput;
import pumpup.io.rpc.dto.AgentDto.RunDetail;
import pumpup.io.rpc.dto.AgentDto.RunListInput;
import pumpup.io.rpc.dto.AgentDto.RunListResult;
import pumpup.io.rpc.dto.AgentDto.RunResumeInput;
import pumpup.io.rpc.dto.AgentDto.RunSubmitDataInput;
import pumpup.io.rpc.dto.AgentDto.RunSubmitFormInput;
import com.pumpup.jrpc.api.*;

/// `runs.*` procedures — case discovery, creation (by hand or from a form), data submission, and lifecycle
/// (cancel / resume / delete) for the SPA. No rename (the name is immutable).
@Service
@RpcEndpoint(prefix = "runs", surface = "spa")
@RequiredArgsConstructor
public class RunsEndpoint implements RpcBean {

  private final RunRepository runRepository;
  private final AgentRepository agentRepository;
  private final RunService runService;
  private final ProjectAccess projectAccess;
  private final EventIngestService eventIngestService;
  private final HumanInputService humanInputService;
  private final HitlQueryService hitlQueryService;
  private final HitlSearchService hitlSearchService;
  private final RunLoopService runLoopService;
  private final RpcDtoMapper mapper;

  /// `runs.list` — runs optionally filtered by project, agent, status and/or parent run. No pagination (pre-launch).
  /// Query, member-gated when a project is named.
  @Query
  public RunListResult list(RunListInput in) {
    var items = hitlSearchService.searchRuns(in.projectId(), in.agentId(), in.status(), null, in.parentRunId())
        .stream()
        .map(mapper::toRunRow)
        .toList();
    return new RunListResult(items);
  }

  /// `runs.get` — the live case view: the input, working and output areas, open requests.
  /// Query, member-gated.
  @Query
  public RunDetail get(IdWrapper in) {
    projectAccess.requireMember(ProjectOf.RUN, in.id());
    return mkDetail(in.id());
  }

  /// The run's detail with its open requests and its parent; no member check, the calling procedure made it.
  private RunDetail mkDetail(ObjectId id) {
    var run = runRepository.findByIdThrow(id);
    var openRequests = hitlQueryService.findOpenRequests(run).stream()
        .map(mapper::toQueueRow)
        .toList();
    // a deleted parent leaves no ref
    var parent = run.origin().findParent()
        .flatMap(p -> runRepository.findById(p.runId()))
        .map(mapper::toRunRef)
        .orElse(null);
    return mapper.toRunDetail(run, openRequests, parent);
  }

  /// `runs.create` — start a named run in the agent's initial step; the `run_created` event kicks
  /// off the agent loop. Mutation, member-gated.
  @Mutation
  public RunDetail create(RunCreateInput in) {
    projectAccess.requireMember(ProjectOf.AGENT, in.agentId());
    var agent = agentRepository.findByIdThrow(in.agentId());
    var input = new RunData(in.data(), in.files(), in.text());
    var run = eventIngestService.createRun(agent, in.name(), input, new Origin.ManualOrigin());
    return mkDetail(run.id());
  }

  /// `runs.submitForm` — start a run of the form's agent from its filled-in answers. Mutation, member-gated.
  @Mutation
  public RunDetail submitForm(RunSubmitFormInput in) {
    projectAccess.requireMember(ProjectOf.FORM, in.formId());
    var run = humanInputService.submitForm(in.formId(), in.answers(), in.notes(), false);
    return mkDetail(run.id());
  }

  /// `runs.cancel` — halt by fiat: already-finished runs are unchanged. Mutation, member-gated.
  @Mutation
  public RunDetail cancel(RunCancelInput in) {
    projectAccess.requireMember(ProjectOf.RUN, in.id());
    runLoopService.cancelRun(in.id(), in.reason());
    return mkDetail(in.id());
  }

  /// `runs.resume` — un-halt a CANCELLED/ERROR run from its current step; the revival note (the reason, when
  /// given) restarts its loop. Mutation, member-gated.
  @Mutation
  public RunDetail resume(RunResumeInput in) {
    projectAccess.requireMember(ProjectOf.RUN, in.id());
    eventIngestService.resumeRun(in.id(), in.reason(), Types.Actor.HUMAN);
    return mkDetail(in.id());
  }

  /// `runs.submitData` — a human's working data patch, working files and/or checklist ticks, routed
  /// through the audited ingest as a human-sourced `action` event. Mutation, member-gated.
  @Mutation
  public RunDetail submitData(RunSubmitDataInput in) {
    projectAccess.requireMember(ProjectOf.RUN, in.id());
    var run = runRepository.findByIdThrow(in.id());
    var agent = agentRepository.findByIdThrow(run.agentId());
    var text = Objects.requireNonNullElse(in.description(), "Run data updated");
    var patch = Objects.requireNonNullElse(in.dataPatch(), Types.MetadataPatch.empty());
    var working = new WorkingPatch(patch, in.addFiles());
    var action = new Payload.Action(text, new org.bson.Document(), working, OutputPatch.empty(),
        in.checklistTicks());
    eventIngestService.ingest(agent, run.id(), Types.Actor.HUMAN, action, null);
    return mkDetail(in.id());
  }

  /// `runs.delete` — hard delete with its events. Mutation, owner-gated.
  @Mutation
  public IdWrapper delete(IdWrapper in) {
    projectAccess.requireOwner(ProjectOf.RUN, in.id());
    runService.deleteRun(in.id());
    return in;
  }
}
