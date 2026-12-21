package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.bson.types.ObjectId;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.google.common.util.concurrent.Striped;

import pumpup.core.upload.UploadService;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Event.ChildResult;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.external.AppEvents;
import pumpup.infra.auth.AuthUtils;

/// Ends a run's wait for the runs it started: when its strategy is met, cancel the live rest and record `runs_joined`
/// with the run's own copies of their output files, which starts its next turn. A join is checked when it opens and
/// when one of its runs stops or is deleted; a deleted run drops out of the results. Deleting a run that waits cancels
/// the runs it waits for.
@Slf4j
@Service
@RequiredArgsConstructor
public class RunJoinService {

  /// The stop reason of a run the join cancelled.
  static final String WAIT_ENDED = "the wait ended";

  /// The stop reason of a run cancelled because the run waiting for it was deleted.
  private static final String WAITER_DELETED = "the run waiting for it was deleted";

  private final RunRepository runRepository;
  private final AgentRepository agentRepository;
  private final TenantStore tenantStore;
  private final EventIngestService eventIngestService;
  private final RunLoopService runLoopService;
  private final UploadService uploadService;

  /// One check at a time per run, so a check after a close finds the wait closed.
  private final Striped<Lock> joinLocks = Striped.lock(64);

  /// A join that opens may be met already; a run that stops may end its parent's wait.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onHitlEventRecorded(AppEvents.HitlEventRecorded e) {
    // async: an AFTER_COMMIT callback still holds the committed transaction, which the cancels would join
    switch (e.event().eventType()) {
      // a run can stop before its caller's join opens, so the opening checks it once
      case RUNS_STARTED -> checkJoin(e.event().runId());
      case RUN_STOPPED -> runRepository.findById(e.event().runId())
          .flatMap(child -> child.origin().findParent())
          .ifPresent(parent -> checkJoin(parent.runId()));
      default -> {
      }
    }
  }

  /// A deleted run drops out of its parent's wait, which may end it; the live runs it waited for are cancelled.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onRunDeleted(AppEvents.RunDeleted e) {
    if (e.parentRunId() instanceof ObjectId parentId)
      checkJoin(parentId);
    if (e.join() instanceof Run.Join join)
      runRepository.findAllById(join.runIds()).stream().filter(child -> !child.finished())
          .forEach(child -> runLoopService.cancelRun(child.id(), WAITER_DELETED));
  }

  /// End the run's wait if its strategy is met; a run that waits for nothing is left alone.
  public void checkJoin(ObjectId parentId) {
    // a close's cancels each check the wait again; they wait here, then find it closed
    var lock = joinLocks.get(parentId);
    lock.lock();
    try {
      runRepository.findById(parentId)
          .flatMap(parent -> Optional.ofNullable(parent.join()))
          .ifPresent(join -> closeIfReady(parentId, join));
    } finally {
      lock.unlock();
    }
  }

  /// How a waited-for run stands.
  private enum Outcome {
    LIVE,
    SUCCESS,
    FAILURE
  }

  /// Decide on the strategy whether the wait is over, and close it if so.
  private void closeIfReady(ObjectId parentId, Run.Join join) {
    var children = runRepository.findAllById(join.runIds());
    var outcomes = children.stream().map(this::findOutcome).toList();
    var allStopped = !outcomes.contains(Outcome.LIVE);
    var ready = switch (join.strategy()) {
      case ALL -> allStopped;
      case ALL_SUCCESSFUL -> allStopped || outcomes.contains(Outcome.FAILURE);
      case ANY_SUCCESSFUL -> allStopped || outcomes.contains(Outcome.SUCCESS);
    };
    if (ready)
      closeJoin(parentId, join, children);
  }

  /// Cancel the live rest of the join's runs, then record the results on the parent with its copies of their files.
  private void closeJoin(ObjectId parentId, Run.Join join, List<Run> children) {
    // results first: a run cancelled below reads CANCELLED either way
    var results = children.stream().map(this::findChildResult).toList();
    // cancel before close: a JVM stop between the two leaves the join open, and the boot check finishes both
    children.stream().filter(c -> !c.finished()).forEach(c -> runLoopService.cancelRun(c.id(), WAIT_ENDED));
    // copied outside the close's transaction; a close that changes nothing leaves its copies to the orphan sweep
    var childOutputs = children.stream().map(this::copyOutput).toList();
    var joined = new Payload.RunsJoined(join.startedEventId(), join.strategy(), results);
    eventIngestService.closeJoin(parentId, joined, childOutputs);
  }

  /// `child`'s output for its parent, with new uploads in place of its files: an upload has one owner.
  private Run.ChildOutput copyOutput(Run child) {
    var output = child.output();
    // one upload read and one insert per child; a join over many runs could batch them across its children
    var files = uploadService.copyAttachments(output.files());
    var copied = new RunData(output.data(), files, output.text());
    return new Run.ChildOutput(child.id(), copied);
  }

  /// Where `child` stands: a success is DONE on a step outside the FAILED group.
  private Outcome findOutcome(Run child) {
    return switch (child.status()) {
      case RUNNING, WAITING -> Outcome.LIVE;
      case CANCELLED, ERROR -> Outcome.FAILURE;
      case DONE -> switch (findStepGroup(child)) {
        case FAILED -> Outcome.FAILURE;
        case READY, IN_PROGRESS, COMPLETE -> Outcome.SUCCESS;
      };
    };
  }

  /// The parent's view of `child`; a live child is reported as the join's cancel leaves it.
  private ChildResult findChildResult(Run child) {
    return switch (child.status()) {
      case RUNNING, WAITING -> new ChildResult(child.id(), child.name(), Run.Status.CANCELLED, null, WAIT_ENDED,
          child.output());
      case CANCELLED, ERROR -> new ChildResult(child.id(), child.name(), child.status(), null, child.stopReason(),
          child.output());
      case DONE -> new ChildResult(child.id(), child.name(), child.status(), findStepGroup(child),
          child.stopReason(), child.output());
    };
  }

  /// The group of `child`'s current step. Read only for a DONE run: its agent exists, as a deleted agent takes its
  /// runs with it.
  private StepGroup findStepGroup(Run child) {
    var agent = agentRepository.findByIdThrow(child.agentId());
    return agent.currentStepOf(child).group();
  }

  /// Restart recovery: finish each wait whose last child stopped while the JVM was down, or whose close it cut off.
  public void checkOpenJoins() {
    var waiting = runRepository.findByStatusIn(Set.of(Run.Status.RUNNING)).stream()
        .filter(Run::waitsForRuns).toList();
    if (!waiting.isEmpty()) {
      var tenant = tenantStore.get();
      AuthUtils.setCurrentAuthExplicitly(AuthUtils.getOrgSystemToken(tenant));
      try {
        waiting.forEach(run -> {
          try {
            checkJoin(run.id());
          } catch (RuntimeException e) {
            // one failed wait must not stop the boot
            log.error("run-join boot check failed for run {}", run.id(), e);
          }
        });
      } finally {
        SecurityContextHolder.clearContext();
      }
    }
    log.info("run-join boot check: {} waiting runs checked", waiting.size());
  }
}
