package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.common.services.TxnConflictRetry;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.PaymentRequiredException;
import pumpup.core.billing.BillingOperations;
import pumpup.core.integration.McpConnectionService;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.integration.McpConnection;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.config.properties.RunLoopProps;

/// Orchestrates HITL event writes: retry-wrapped entry points over the atomic transactional cores in
/// [RunService], and the billing-gated run starts. Publishing lives at the insert chokepoint
/// (`RunService.recordEvent`), not here.
@Slf4j
@Service
@RequiredArgsConstructor
public class EventIngestService {

  private final RunService runService;
  private final AgentService agentService;
  private final BillingOperations billingService;
  private final ProjectRepository projectRepository;
  private final McpConnectionService mcpConnectionService;
  private final RunLoopProps props;
  private final AnalyticsService analytics;

  /// Ingest one generic event, dispatched by payload type between plain append and transactional apply.
  public Event ingest(Agent agent, ObjectId runId, Types.Actor source, Payload payload,
      @Nullable String transitionsTo) {
    return runWithConflictRetry(() -> dispatch(agent, runId, source, payload, transitionsTo));
  }

  /// Route to the transactional apply (default) or a plain append for the inert events; requests,
  /// responses and lifecycle payloads have their own entry points.
  private Event dispatch(Agent agent, ObjectId runId, Types.Actor source, Payload payload,
      @Nullable String transitionsTo) {
    return switch (payload) {
      case Payload.Note _,Payload.Assignment _,Payload.RunsStarted _,Payload.ResultsPublished _ ->
        runService.recordSimple(agent, runId, source, payload);
      // exception/timeout only need the transactional apply when they carry a transition
      case Payload.ExceptionRaised _,Payload.Timeout _ when transitionsTo == null ->
        runService.recordSimple(agent, runId, source, payload);
      case Payload.Action _,Payload.ExceptionRaised _,Payload.Timeout _ ->
        runService.recordAndApply(agent, runId, source, payload, transitionsTo);
      case Payload.ApprovalRequested _,Payload.ElicitationRequested _ ->
        throw new IllegalArgumentException("Requests go through openRequest");
      case Payload.ApprovalDecided _,Payload.ElicitationProvided _,Payload.ElicitationDeclined _ ->
        throw new IllegalArgumentException("Responses go through answerRequest");
      case Payload.RunCreated _,Payload.RunStopped _,Payload.RunsJoined _ ->
        throw new IllegalArgumentException("Lifecycle events are recorded by their run ops");
    };
  }

  /// Open a HITL gate: record the request and open the run's wait.
  public Event openRequest(Agent agent, ObjectId runId, Payload request) {
    return runWithConflictRetry(() -> runService.openRequest(agent, runId, request));
  }

  /// Answer an open gate: record the response, apply its optional transition, clear the wait.
  public Event answerRequest(Agent agent, Event request, Payload response, @Nullable String transitionsTo) {
    return runWithConflictRetry(() -> runService.answerRequest(agent, request, response, transitionsTo));
  }

  /// Start a run by hand (SPA, MCP): the tenant's billing must allow it. No retry — a new run has no
  /// concurrent writer.
  public Run createRun(Agent agent, String name, RunData input, Origin origin) {
    billingService.assertCanStartRun();
    return runService.createRun(agent, name, input, origin);
  }

  /// Start a run from an inbound webhook, billing-gated the same way.
  public Run createWebhookRun(Agent agent, RunData input, @Nullable String idempotencyKey) {
    billingService.assertCanStartRun();
    return runService.createWebhookRun(agent, input, idempotencyKey);
  }

  /// One child run to start.
  ///
  /// @param name The child's case name.
  /// @param input What the child is started with.
  public record ChildStart(String name, RunData input) {
  }

  /// Start one run of `target` per entry of `starts`, as children of `caller`, and record the call on `caller`; with a
  /// `joinStrategy`, `caller` waits for them. A [ConflictException] refuses a call from a run that already waits,
  /// a call too deep, or one to an agent in its chain.
  public List<Run> startChildRuns(Agent callerAgent, Run caller, Agent target, List<ChildStart> starts,
      Run.@Nullable JoinStrategy joinStrategy) {
    if (caller.waitsForRuns())
      throw new ConflictException("Run %s already waits for runs; end your turn".formatted(caller.id()));
    var parents = caller.origin().parents();
    // the first run is level 0, so the number of parents is the caller's level
    if (parents.size() >= props.maxChildDepth())
      throw refuseChildCall(caller, "depth",
          "This run is too many levels below the first run; it cannot start more runs");
    var chain = Stream.concat(Stream.of(caller.agentId()), parents.stream().map(Run.Parent::agentId));
    if (chain.anyMatch(target.id()::equals))
      throw refuseChildCall(caller, "recursion",
          "Agent %s is this run's own agent or the agent of a run above it; an agent cannot call itself"
              .formatted(target.name()));

    // one check for the whole call, not one per child
    billingService.assertCanStartRun();
    var self = new Run.Parent(caller.id(), caller.agentId());
    var parents1 = Stream.concat(Stream.of(self), parents.stream()).toList();
    var origin = new Origin.AgentOrigin(parents1);
    // one transaction per child: a call can start hundreds of runs
    var children = starts.stream().map(s -> runService.createRun(target, s.name(), s.input(), origin)).toList();
    var runIds = children.stream().map(Run::id).toList();
    var startedEvent = new Payload.RunsStarted(target.id(), target.name(), runIds, joinStrategy);
    // a child can stop before the join opens: RunJoinService.onHitlEventRecorded checks it on runs_started
    switch (joinStrategy) {
      case null -> ingest(callerAgent, caller.id(), Types.Actor.AGENT, startedEvent, null);
      case Run.JoinStrategy _ ->
        runWithConflictRetry(() -> runService.openJoin(callerAgent, caller.id(), startedEvent));
    }
    return children;
  }

  /// The 409 to throw for a refused child call, its `limits:` analytics event captured with the reason.
  private ConflictException refuseChildCall(Run caller, String reason, String message) {
    analytics.capture("limits:child_call_refused", Map.of("reason", reason, "run_id", caller.id().toString(),
        "agent_id", caller.agentId().toString(), "project_id", caller.projectId().toString(),
        "plan", AuthUtils.getPrincipal().plan()));
    return new ConflictException(message);
  }

  /// Fire a due schedule slot, or consume it unrun when billing refuses the tenant or the project has an unauthorized
  /// MCP
  /// connection — the schedule keeps its cadence either way.
  public void fireSchedule(Agent agent, Instant now) {
    var project = projectRepository.findByIdThrow(agent.projectId());
    var unauthorized = mcpConnectionService.findUnauthorizedConnections(project);
    switch (unauthorized.isEmpty()) {
      case true -> {
        try {
          billingService.assertCanStartRun();
          agentService.fireSchedule(agent, now);
        } catch (PaymentRequiredException e) {
          log.warn("Skipping the due slot of agent {}: {}", agent.id(), e.getMessage());
          agentService.skipSchedule(agent, now);
        }
      }
      // the run would stop at its first turn, so the slot is not spent on it
      case false -> {
        var connectionIds = unauthorized.stream().map(c -> c.id().toString()).toList();
        log.warn("Skipping the due slot of agent {}: MCP connections {} are not active", agent.id(), connectionIds);
        analytics.capture("mcp:schedule_skipped", Map.of("agent_id", agent.id().toString(),
            "project_id", project.id().toString(), "connection_ids", connectionIds));
        agentService.skipSchedule(agent, now);
      }
    }
  }

  /// Close a run's wait for its children under the same conflict retry — two children that stop at once both get here.
  public Optional<Event> closeJoin(ObjectId runId, Payload.RunsJoined joined, List<Run.ChildOutput> childOutputs) {
    return runWithConflictRetry(() -> runService.closeJoin(runId, joined, childOutputs));
  }

  /// Halt a run (CANCELLED/ERROR) under the same conflict retry — a cancel or exhaustion stop can
  /// collide with an in-flight turn writing the same run.
  public Run stopRun(ObjectId runId, Run.Status status, @Nullable String reason) {
    return runWithConflictRetry(() -> runService.stopRun(runId, status, reason, false));
  }

  /// Stop a run CANCELLED until an admin reconnects the `unauthorized` MCP connections, which resumes it.
  public Run stopForConnection(ObjectId runId, List<McpConnection> unauthorized) {
    var labels = unauthorized.stream().map(McpConnection::label).collect(Collectors.joining(", "));
    var reason = "Waiting for an admin to reconnect %s".formatted(labels);
    return runWithConflictRetry(() -> runService.stopRun(runId, Run.Status.CANCELLED, reason, true));
  }

  /// Resume a halted run under the same conflict retry; `source` resumed it (HUMAN, or PLATFORM on a reconnect).
  public Run resumeRun(ObjectId runId, @Nullable String reason, Types.Actor source) {
    return runWithConflictRetry(() -> runService.resumeRun(runId, reason, source));
  }

  /// Run the write under the transient-conflict retry. A rolled-back attempt's publish registration is
  /// discarded with its transaction, so only the committed attempt notifies.
  private <T> T runWithConflictRetry(Supplier<T> write) {
    // a retry re-executes against fresh state: the rival has already committed, so the state guards
    // (transition legality, waitingSince) decide — a retried loser surfaces as 409, never a duplicate
    // `invoke` rethrows the write's own exception, so a conflict or validation failure reaches the caller unwrapped
    return TxnConflictRetry.invoke(write);
  }
}
