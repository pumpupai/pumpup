package pumpup.core.hitl;

import module java.base;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.bson.types.ObjectId;
import org.slf4j.MDC;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions;
import pumpup.core.agent.sandbox.RunWorkspaceService;
import pumpup.core.integration.McpExceptions.ConnectionsFailedException;
import pumpup.core.integration.McpExceptions.ConnectionsUnauthorizedException;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.common.Types;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.domain.integration.McpConnection;
import pumpup.external.AppEvents;
import pumpup.external.AnalyticsService;
import pumpup.infra.ai.FailedFinishAdvisor.FailedFinishException;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.LogContextFilter;
import pumpup.infra.config.properties.RunLoopProps;

/// Thread-per-run agent loop: one virtual thread drives each live run. Single JVM by design — the
/// map is the whole mutual-exclusion story, Mongo is restart durability, the event log the signal bus.
@Slf4j
@Service
@RequiredArgsConstructor
public class RunLoopService {

  /// The stop reason of a run cancelled because the run waiting for it was.
  private static final String WAITER_CANCELLED = "the run waiting for it was cancelled";

  /// How long shutdown waits on a loop before giving up on it — an unwind is instant unless a turn is mid-call.
  private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(5);

  private final RunLoopProps props;
  private final RunRepository runRepository;
  private final AgentRepository agentRepository;
  private final TenantStore tenantStore;
  private final EventIngestService eventIngestService;
  private final RunWorkspaceService workspaceService;
  private final RunAgent runAgent;
  private final AnalyticsService analytics;
  private final MeterRegistry meters;

  private final ConcurrentHashMap<ObjectId, RunLoop> loops = new ConcurrentHashMap<>();

  /// Turn retry, built from props on first use (a blank final can't be read in a field initializer).
  private final LazyConstant<RetryTemplate> turnRetry = LazyConstant.of(this::mkTurnRetry);

  /// Model-concurrency bound across all loops — held only while a turn is in flight, never across backoff.
  private final LazyConstant<Semaphore> turnPermits = LazyConstant.of(this::mkTurnPermits);

  /// Same blank-final dance as [#mkTurnRetry]. The free-permit gauge is the model-pressure signal for Stackdriver.
  private Semaphore mkTurnPermits() {
    var permits = new Semaphore(props.maxConcurrentTurns());
    Gauge.builder("pumpup.run.turn.permits", permits, Semaphore::availablePermits).register(meters);
    return permits;
  }

  /// Total attempts = 1 + retries. An interrupt is cancellation, never retried (matched through causes too); nor is
  /// an unauthorized MCP connection, which waits for an admin.
  private RetryTemplate mkTurnRetry() {
    return new RetryTemplate(RetryPolicy.builder()
        .maxRetries(props.maxAttempts() - 1)
        .delay(props.retryBackoff())
        .excludes(InterruptedException.class, ConnectionsUnauthorizedException.class)
        .build());
  }

  /// Idempotent spawn. The single `enabled` guard — every spawn path funnels through here; the flag
  /// only exists for tests (a profile check can't be flipped back on per test context, a property can).
  private void startRun(Run run) {
    if (!props.enabled())
      return;
    // started inside the map insert: a same-key remove blocks on the bin until the mapping lands,
    // so even an instantly-exiting loop can't strand a stale entry
    loops.computeIfAbsent(run.id(), _ -> {
      var loop = new RunLoop(run);
      loop.thread.start();
      return loop;
    });
  }

  /// Cancel a run by fiat, and the runs it waits for with it; an already-finished run is unchanged.
  public Run cancelRun(ObjectId runId, @Nullable String reason) {
    // the stop event is the durable record; the interrupt only unwinds a mid-turn loop promptly
    var run = eventIngestService.stopRun(runId, Run.Status.CANCELLED, reason);
    interrupt(runId);
    // the call depth limit bounds the recursion; runs started without a wait go on
    if (run.join() instanceof Run.Join join)
      runRepository.findAllById(join.runIds()).stream().filter(child -> !child.finished())
          .forEach(child -> cancelRun(child.id(), WAITER_CANCELLED));
    return run;
  }

  /// Deregister the loop, then interrupt it so a parked wait or in-flight turn unwinds now.
  public void interrupt(ObjectId runId) {
    // deregistering first is what lets an immediate resume spawn a fresh loop while this one still unwinds
    if (loops.remove(runId) instanceof RunLoop loop)
      loop.thread.interrupt();
  }

  /// Every fresh event is a wake signal: nudge the run's live loop, or spawn one.
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onHitlEventRecorded(AppEvents.HitlEventRecorded e) {
    // after commit, so the run read below sees the writer's state; fallback keeps the non-transactional
    // ingest path (EventIngestService.dispatch) firing too
    switch (loops.get(e.event().runId())) {
      case RunLoop loop -> {
        // a human in the loop, or the end of a wait for runs, restarts the agent's turn budget
        if (e.event().source() == Types.Actor.HUMAN || e.event().eventType() == Event.EventType.RUNS_JOINED)
          loop.agentTurns.set(0);
        loop.wake.release();
      }
      // run_created included, so creation is what starts a run
      case null -> runRepository.findById(e.event().runId())
          .filter(run -> !run.finished())
          .ifPresent(this::startRun);
    }
  }

  /// A deleted run's loop has nothing left to drive: stop it now, not after its retries fail.
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onRunDeleted(AppEvents.RunDeleted e) {
    interrupt(e.runId());
  }

  /// Restart recovery: the map died with the JVM, so respawn every agent-actionable run.
  public void restartLoops() {
    // boot thread carries no principal, so the scan is cross-tenant; each loop mints its own tenant token
    var running = runRepository.findByStatusIn(Set.of(Run.Status.RUNNING));
    // WAITING / human-court runs and runs waiting for runs need no thread here — their next event respawns them via
    // onHitlEventRecorded
    var actionable = running.stream().filter(run -> !run.waitsForRuns() && isOnAgentStep(run)).toList();
    actionable.forEach(this::startRun);
    log.info("run-loop boot rescan: {} running, {} respawned", running.size(), actionable.size());
  }

  /// Is the ball in the agent's court — the run's current step agent-owned?
  private boolean isOnAgentStep(Run run) {
    return agentRepository.findById(run.agentId())
        .map(p -> p.currentStepOf(run).owner() == Types.Actor.AGENT)
        .orElse(false);
  }

  /// Context shutdown (incl. DevTools restart): interrupt every loop and wait for it, so a stale thread
  /// can't still be driving a run the next context's boot rescan respawns.
  @PreDestroy
  @SneakyThrows
  void runShutdown() {
    loops.values().forEach(loop -> loop.thread.interrupt());
    for (var loop : loops.values())
      loop.thread.join(SHUTDOWN_GRACE);
  }

  /// One run's loop — the driving virtual thread, the wake signal parks wait on (permits accumulate,
  /// so a wake landing mid-turn is consumed at the next park, not lost), and the drive logic itself.
  private final class RunLoop {
    final Semaphore wake = new Semaphore(0);
    /// Consecutive agent turns with no HUMAN event — the self-wake chain the budget bounds.
    final AtomicInteger agentTurns = new AtomicInteger();
    final Thread thread;

    /// Build the run's driving virtual thread, unstarted; it deregisters itself from `loops` on exit.
    RunLoop(Run run) {
      thread = Thread.ofVirtual().name("run-loop-" + run.id()).unstarted(() -> {
        try {
          runLoop(run.id());
        } finally {
          loops.remove(run.id(), this);
        }
      });
    }

    /// Drive one run to completion or interruption, reacting to wake signals between turns.
    private void runLoop(ObjectId runId) {
      var tenant = tenantStore.get();
      AuthUtils.setCurrentAuthExplicitly(AuthUtils.getOrgSystemToken(tenant));
      // the thread is this run's own, so the keys end with it; no cleanup
      MDC.put(LogContextFilter.MDC_TENANT_ID, tenant.id().toHexString());
      MDC.put(LogContextFilter.MDC_RUN_ID, runId.toHexString());
      try {
        // a cancel deregisters this loop before interrupting it, so a swallowed interrupt can cost one extra turn
        while (true) {
          // reload each iteration: definitions re-read at turn boundaries, never mid-turn
          var run = runRepository.findById(runId).orElse(null);
          if (run == null)
            return;
          switch (run.status()) {
            // the workspace delete is kept off for launch: a finished run's workspace is what we ssh in to read
            case DONE -> {
              // workspaceService.remove(run);
              return;
            }
            case CANCELLED, ERROR -> {
              return;
            }
            case RUNNING, WAITING -> {
            }
          }
          var agent = agentRepository.findById(run.agentId()).orElseThrow();
          // a run waiting for runs parks until `runs_joined`
          if (run.status() == Run.Status.RUNNING && !run.waitsForRuns()
              && agent.currentStepOf(run).owner() == Types.Actor.AGENT) {
            // the budget bites where the next agent turn would start, so a turn that parked the run on a human
            // (a gate, a human-owned step) is never the one halted
            if (agentTurns.get() >= props.maxAgentTurns()) {
              analytics.capture("limits:agent_turns_exhausted", Map.of("run_id", run.id().toString(),
                  "agent_id", run.agentId().toString(), "project_id", run.projectId().toString(),
                  "plan", AuthUtils.getPrincipal().plan(), "turns", props.maxAgentTurns()));
              eventIngestService.stopRun(runId, Run.Status.ERROR,
                  "Agent turn budget exhausted: %d turns without a human event".formatted(props.maxAgentTurns()));
              return;
            }
            runTurn(agent, run);
          }
          // park on wake until the next signal; a timed-out park exits the loop, same as after a restart —
          // the next event respawns it
          if (!wake.tryAcquire(props.gateBlockTimeout().toMillis(), TimeUnit.MILLISECONDS))
            return; // parked out the whole window with no signal
        }
      } catch (InterruptedException _) {
        // cancelled — the run was already stopped; just unwind
      } catch (Exception e) {
        // a cancel mid-IO surfaces as a wrapped driver exception with the interrupt flag restored
        if (!Thread.interrupted())
          log.error("run loop {} crashed", runId, e);
      }
    }

    /// One agent turn under [#turnRetry]. Two ways it halts the run ERROR: the turn recorded nothing and hit no tool
    /// limit (a stall), or every attempt threw. An unauthorized MCP connection halts it CANCELLED until the reconnect.
    /// `run_stopped` is the record and `runs.resume` the way back.
    private void runTurn(Agent agent, Run run) throws InterruptedException {
      // set by a failed attempt, so the next one tells the model it is a retry and what failed
      var retry = new AtomicReference<RunAgent.@Nullable Retry>();
      try {
        var result = turnRetry.get().execute(() -> {
          turnPermits.get().acquire(); // interruptible — a cancel while queued unwinds like any other
          try {
            // the wait in the line can be long: read both again
            var run1 = runRepository.refresh(run);
            var agent1 = agentRepository.refresh(agent);
            return runAgent.turn(agent1, run1, retry.get());
          } catch (Exception e) {
            // each failed attempt, also one a retry then recovers
            log.warn("run {} agent turn attempt failed: {}", run.id(), e.toString(), e);
            // the failed reply is the last attempt's only: any other failure leaves none
            var failure = e instanceof FailedFinishException f ? f.failure() : null;
            var next = switch (retry.get()) {
              case null -> new RunAgent.Retry(2, failure);
              case RunAgent.Retry(var n, _) -> new RunAgent.Retry(n + 1, failure);
            };
            retry.set(next);
            throw e;
          } finally {
            turnPermits.get().release();
          }
        });
        // stall: no event, so no wake permit, so nothing would ever turn this run again; its closing words explain.
        // A limit hit is cut off mid-work, not stalled, so it turns again under the turn budget. Otherwise one look,
        // however many events the turn recorded
        if (wake.drainPermits() == 0 && !result.limitHit()) {
          eventIngestService.stopRun(run.id(), Run.Status.ERROR,
              "Agent stopped without a next step: " + result.status());
          return;
        }
        wake.release();
        agentTurns.incrementAndGet();
      } catch (RetryException e) {
        rethrowInterrupt(e);
        switch (Exceptions.findCause(e, ConnectionsUnauthorizedException.class).orElse(null)) {
          // excluded from retry: the run waits for an admin to reconnect, it has not failed
          case ConnectionsUnauthorizedException unauthorized ->
            eventIngestService.stopForConnection(run.id(), unauthorized.connections());
          case null -> {
            log.warn("run {} agent turn exhausted {} attempts", run.id(), props.maxAttempts(), e);
            meters.counter("pumpup.run.turn.exhausted").increment();
            analytics.capture("errors:turn_attempts_exhausted", Map.of("run_id", run.id().toString(),
                "agent_id", run.agentId().toString(), "project_id", run.projectId().toString(),
                "plan", AuthUtils.getPrincipal().plan(), "attempts", props.maxAttempts(),
                "cause", String.valueOf(e.getCause()),
                "root_cause", NestedExceptionUtils.getMostSpecificCause(e).toString()));
            // the user sees plain words; the raw cause stays in the log and analytics
            var reason = switch (Exceptions.findCause(e, ConnectionsFailedException.class).orElse(null)) {
              case ConnectionsFailedException failed -> {
                var labels = failed.connections().stream().map(McpConnection::label).collect(Collectors.joining(", "));
                // bound MCP connections failed to load every attempt
                yield "The agent could not reach %s after %d tries. Check the connection, then resume the run to try again."
                    .formatted(labels, props.maxAttempts());
              }
              case null ->
                "The agent hit an error and stopped after %d tries. We're looking into it. Resume the run to try again."
                    .formatted(props.maxAttempts());
            };
            eventIngestService.stopRun(run.id(), Run.Status.ERROR, reason);
          }
        }
      }
    }

    /// A cancel interrupt surfaces wrapped (excluded from retry, or thrown mid-backoff) — unwind, don't halt the run.
    private void rethrowInterrupt(RetryException e) throws InterruptedException {
      var interrupt = Exceptions.findCause(e, InterruptedException.class);
      if (interrupt.isPresent())
        throw interrupt.get();
    }
  }
}
