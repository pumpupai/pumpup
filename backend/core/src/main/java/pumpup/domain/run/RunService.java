package pumpup.domain.run;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import com.google.common.collect.Sets;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.event.Level;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pumpup.common.Records;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.project.Agent;
import pumpup.domain.common.Types;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.data.Upload.Owner;
import pumpup.domain.run.Event.ChecklistTick;
import pumpup.domain.run.Event.OutputPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.Event.WorkingPatch;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.RunChecklistItem;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.RunTypes.RunFiles;
import pumpup.domain.run.RunTypes.Working;
import pumpup.domain.run.Run.Origin;
import pumpup.external.AppEvents;
import pumpup.external.AnalyticsService;

/// The run aggregate's transactional write unit: create/delete runs, the lifecycle ops, append events,
/// enforce declared transitions, and apply an event's effects to the live run — atomically. Conflict
/// retry stays in the core ingest service; every durable event publishes once, from the single insert
/// path in [#recordEvent].
@Slf4j
@Service
@RequiredArgsConstructor
public class RunService {

  private final RunRepository runRepository;
  private final EventRepository eventRepository;
  private final UploadClaimService uploadClaimService;
  private final ApplicationEventPublisher publisher;
  private final Clock clock;
  private final AnalyticsService analytics;

  /// Timestamp suffix of a derived run name, e.g. `Claims · 2024-01-15 02:00 PST`.
  private static final DateTimeFormatter TIMED_NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z", Locale.US);

  /// Create a named run in the agent's initial step with its `input`, stamped with its trigger `origin`; the
  /// opening `run_created` event is also what starts its agent loop. The one create path for every trigger.
  @Transactional
  public Run createRun(Agent agent, String name, RunData input, Origin origin) {
    // a label names one file: the workspace and every request reference key on it
    var labels = input.files().stream().map(Types.Attachment::label).toList();
    if (Set.copyOf(labels).size() != labels.size())
      throw new ValidationException("Input files must have distinct names");

    var initial = agent.steps().stepOf(agent.steps().initialStepId());
    var run = Run.create(agent.projectId(), agent.id(), name.trim(), initial.id(), input, origin)
        .withChecklist(mkEnteredChecklist(Map.of(), initial));
    var inserted = runRepository.insert(run);
    var event = Event.mkRunCreated(agent.projectId(), agent.id(), inserted.id(), initial, inserted.name(),
        input);
    var recorded = recordEvent(event);
    // the only write of input: no later event carries an input patch
    claimAttachments(inserted, input.files(), recorded.id());
    return inserted;
  }

  /// Materialise `to`'s checklist template onto the run's map when first entered — label snapshots, all
  /// unchecked.
  private static Map<String, List<RunChecklistItem>> mkEnteredChecklist(
      Map<String, List<RunChecklistItem>> current, Step to) {
    // re-entry (remap) or an empty template leaves the map alone: entered entries are immutable,
    // un-entered steps still track the live template
    if (current.containsKey(to.id()) || to.checklist().isEmpty())
      return current;
    var entered = new HashMap<>(current);
    var stepItems = to.checklist().stream().map(label -> new RunChecklistItem(label, false, null, null)).toList();
    entered.put(to.id(), stepItems);
    return entered;
  }

  /// Create a run from an inbound webhook: `input` is taken as-is, named by the UTC receipt time.
  /// A replay (same event id) returns the existing run; the unique partial index makes a race a 409.
  @Transactional
  public Run createWebhookRun(Agent agent, RunData input, @Nullable String idempotencyKey) {
    return Optional.ofNullable(idempotencyKey)
        .flatMap(key -> runRepository.findByAgentIdAndOriginIdempotencyKey(agent.id(), key))
        .orElseGet(() -> {
          var runName = mkTimedName(agent.name(), clock.instant(), ZoneId.of("UTC"));
          return createRun(agent, runName, input, new Origin.WebhookOrigin(idempotencyKey));
        });
  }

  /// `<name> · <at in zone>` — the name of a trigger-created run the caller didn't name.
  public static String mkTimedName(String name, Instant at, ZoneId zone) {
    return "%s · %s".formatted(name, TIMED_NAME.format(at.atZone(zone)));
  }

  /// Hard-delete a run and its events atomically.
  @Transactional
  public void deleteRun(ObjectId runId) {
    var run = runRepository.findByIdThrow(runId);
    deleteRuns(List.of(run));
    analytics.capture("project:run_delete", Map.of("run_id", runId.toString(), "agent_id", run.agentId().toString(),
        "project_id", run.projectId().toString()));
  }

  /// Hard-delete `runs` with their events and agent sessions, and release every upload they held so the hourly sweep
  /// reclaims the blobs.
  /// The one delete path for runs: a run delete and an agent's cascade both come here.
  private void deleteRuns(List<Run> runs) {
    var runIds = runs.stream().map(Run::id).toList();
    runs.stream()
        .flatMap(r -> Stream.concat(Stream.of(r.input().files(), r.working().files(), r.output().files()),
            r.childOutputs().stream().map(c -> c.output().files())))
        .flatMap(List::stream).map(Types.Attachment::uploadId).distinct().forEach(uploadClaimService::release);
    eventRepository.deleteByRunIdIn(runIds);
    runRepository.deleteAllById(runIds);
    // one nudge each, coalesced by the stream, so the tabs drop the runs; a run waiting for one checks its wait, and
    // the runs a deleted run waits for are cancelled; its agent session goes
    runs.forEach(run -> {
      var parentRunId = run.origin().findParent().map(Run.Parent::runId).orElse(null);
      publisher.publishEvent(new AppEvents.RunDeleted(run.agentId(), run.id(), parentRunId,
          run.join()));
    });
  }

  /// Delete every run of the deleted agent, in the agent-delete transaction.
  @EventListener
  public void onAgentDeleted(AppEvents.AgentDeleted e) {
    deleteRuns(runRepository.findByAgentId(e.agent().id()));
  }

  /// Halt a run — the platform lifecycle op behind cancel (CANCELLED) and retry-exhaustion (ERROR); `autoResume`
  /// marks a system stop that a reconnect undoes. DONE is minted only by terminal entry, never here. Idempotent: an
  /// already-finished run returns unchanged.
  @Transactional
  public Run stopRun(ObjectId runId, Run.Status status, @Nullable String reason, boolean autoResume) {
    final var halt = switch (status) {
      case CANCELLED, ERROR -> status;
      case RUNNING, WAITING, DONE -> throw new IllegalArgumentException("Not a halt status: " + status);
    };
    return runRepository.updateById(runId, run -> {
      if (run.finished())
        return run;
      var level = halt == Run.Status.ERROR ? Level.WARN : Level.INFO;
      log.atLevel(level).log("run stopped run={} status={} reason={}", run.id(), halt, reason);
      // `run_stopped` is the halt's record — publishing it wakes notifications and the run loop
      recordEvent(Event.mkRunStopped(run.projectId(), run.agentId(), run.id(),
          new Payload.RunStopped(halt, null, null, reason)));
      // waitingSince survives the halt — it's what a resume restores the still-open gate from
      return run.withStatus(halt).withStopReason(reason).withAutoResume(autoResume);
    });
  }

  /// Resume a halted run — the inverse of [#stopRun]: CANCELLED/ERROR back to its current step, stop reason and
  /// `autoResume` cleared. The revival note is `source`'s audit record, its `reason` the steer for the next turn.
  @Transactional
  public Run resumeRun(ObjectId runId, @Nullable String reason, Types.Actor source) {
    return runRepository.updateById(runId, run -> switch (run.status()) {
      case RUNNING, WAITING, DONE ->
        throw new ConflictException("Run %s is not halted; nothing to resume".formatted(run.id()));
      case CANCELLED, ERROR -> {
        var text = reason == null ? "Run resumed" : "Run resumed: %s".formatted(reason);
        recordEvent(Event.of(run.projectId(), run.agentId(), run.id(),
            source, Types.Actor.AGENT, new Payload.Note(text, false)));
        // a request left open by the halt resumes into the wait, not into agent work
        final var status = run.waitingSince() != null ? Run.Status.WAITING : Run.Status.RUNNING;
        yield run.withStatus(status).withStopReason(null).withAutoResume(false);
      }
    });
  }

  /// Move each live run of `agent` that `steps` strands onto its `remap` target — refused (409) if one has none.
  /// Joins the steps edit's transaction.
  public void remapStrandedRuns(Agent agent, Steps steps, Map<String, String> remap) {
    var stranded = runRepository.findLiveByAgentId(agent.id()).stream()
        .filter(run -> isStranded(steps, run))
        .toList();
    var replacements = mkReplacements(agent.steps(), steps, stranded, remap);
    replacements.forEach((to, runs) -> runs.forEach(run -> remapRun(agent.steps(), run, to)));
  }

  /// A live run is stranded by the replacement when its step is gone, or survives with no way out.
  private boolean isStranded(Steps steps, Run run) {
    return steps.findStepById(run.currentStepId()).map(Step::terminal).orElse(true);
  }

  /// Group the stranded runs by the step they move onto. An edit that leaves any of them unaccounted
  /// for is refused rather than half-applied.
  private Map<Step, List<Run>> mkReplacements(Steps current, Steps replacement, List<Run> stranded,
      Map<String, String> remap) {
    // stranded steps the caller named no target for, and how many runs sit on each
    var uncovered = stranded.stream().map(Run::currentStepId).filter(step -> !remap.containsKey(step))
        .collect(Collectors.groupingBy(Function.identity(), TreeMap::new, Collectors.counting()));
    if (!uncovered.isEmpty()) {
      var detail = uncovered.entrySet().stream()
          .map(e -> "%s (%s): %d run(s)".formatted(e.getKey(),
              current.findStepById(e.getKey()).map(Step::label).orElse("deleted"), e.getValue()))
          .collect(Collectors.joining("; "));
      throw new ConflictException("Steps edit strands live runs — nominate a remap target for " + detail);
    }
    // destination step in the replacement graph → the runs landing on it; a terminal one closes them
    return stranded.stream().collect(Collectors.groupingBy(
        run -> resolveReplacementStep(replacement, remap.get(run.currentStepId()))));
  }

  /// The nominated destination, resolved against the replacement graph.
  private Step resolveReplacementStep(Steps replacement, @Nullable String toStepId) {
    return Optional.ofNullable(toStepId).flatMap(replacement::findStepById)
        .orElseThrow(() -> new ValidationException("Remap target is not a declared step: " + toStepId));
  }

  /// Move one stranded run onto its replacement step, recording the administrative move as a PLATFORM
  /// `action`.
  private void remapRun(Steps before, Run run, Step to) {
    var fromLabel = before.findStepById(run.currentStepId()).map(Step::label).orElse(run.currentStepId());
    var description = "Steps edited — run moved from %s to %s".formatted(fromLabel, to.label());
    // bypasses resolveTransition — the edge to `to` may no longer exist in the current graph
    recordEvent(Event.of(run.projectId(), run.agentId(), run.id(), Types.Actor.PLATFORM,
        Types.Actor.PLATFORM,
        new Payload.Action(description, new Document(), WorkingPatch.empty(), OutputPatch.empty(), List.of()))
        .movedTo(to));
    // a terminal destination closes the run here, abandoning any open request with it
    closeRunIfTerminal(run, to);

    final var closing = to.terminal();
    final var moved = run.withCurrentStepId(to.id())
        .withStatus(closing ? Run.Status.DONE : run.status())
        .withStopReason(closing ? mkStopReason(to) : run.stopReason())
        .withWaitingSince(closing ? null : run.waitingSince())
        .withChecklist(mkEnteredChecklist(run.checklist(), to));
    runRepository.save(moved);
  }

  /// The atomic ingest unit for run-mutating events: resolve the run, validate the transition, insert
  /// the event, then apply its effects — all in one transaction (illegal → [ConflictException] rolls back).
  @Transactional
  public Event recordAndApply(Agent agent, ObjectId runId, Types.Actor source, Payload payload,
      @Nullable String transitionsTo) {
    var run = resolveRun(agent, runId);
    // only an `action` carries governed data (the two patches + ticks); every other payload mutates nothing here
    final WorkingPatch working = (payload instanceof Payload.Action a) ? a.working() : WorkingPatch.empty();
    final OutputPatch output = (payload instanceof Payload.Action a) ? a.output() : OutputPatch.empty();
    final List<ChecklistTick> ticks = (payload instanceof Payload.Action a) ? a.checklistTicks() : List.of();

    // an open gate parks the run: the agent may still record, but not move it — the human answer clears the wait
    if (source == Types.Actor.AGENT && transitionsTo != null && run.waitingSince() != null)
      throw new ConflictException("Open request on run %s blocks transitions".formatted(run.id()));

    var step = agent.currentStepOf(run);
    var target = resolveTransition(agent, run, step, transitionsTo);
    var event = Event.of(run.projectId(), run.agentId(), run.id(), source, step.owner(),
        payload);
    var recorded = recordEvent(target == null ? event : event.movedTo(target));
    var added = Stream.concat(working.addFiles().stream(), output.addFiles().stream()).toList();
    claimAttachments(run, added, recorded.id());
    // the wait can't change here — requests and responses go through their own ops — so it passes through
    updateRun(run, working, output, target, ticks, source, run.waitingSince());
    return recorded;
  }

  /// Append a non-mutating event (e.g. `note`): resolve the run and insert. No transition and no
  /// run update, so no transaction needed.
  public Event recordSimple(Agent agent, ObjectId runId, Types.Actor source, Payload payload) {
    var run = resolveRun(agent, runId);
    var step = agent.currentStepOf(run);
    return recordEvent(
        Event.of(run.projectId(), run.agentId(), run.id(), source, step.owner(),
            payload));
  }

  /// Record a HITL request (the agent asking) and open the run's wait — one open request per run;
  /// a second while one is open is a 409.
  @Transactional
  public Event openRequest(Agent agent, ObjectId runId, Payload request) {
    var run = resolveRun(agent, runId);
    var refs = switch (request) {
      case Payload.ApprovalRequested ar -> ar.attachments();
      case Payload.ElicitationRequested er -> er.attachments();
      default -> throw new IllegalArgumentException("Not a request payload: " + request.type());
    };
    validateAttachmentRefs(refs, run);
    if (run.waitingSince() != null)
      throw new ConflictException("Run %s already has an open request".formatted(run.id()));
    var step = agent.currentStepOf(run);
    var recorded = recordEvent(Event.of(run.projectId(), run.agentId(), run.id(),
        Types.Actor.AGENT, step.owner(), request));
    updateRun(run, WorkingPatch.empty(), OutputPatch.empty(), null, List.of(), Types.Actor.AGENT,
        recorded.timestamp());
    return recorded;
  }

  /// Hard-reject a request that renders a file (payload `attachments`) not on the run, in any of its
  /// three areas. Lets the agent correct early.
  private void validateAttachmentRefs(List<ObjectId> refs, Run run) {
    if (refs.isEmpty())
      return;
    var attachedIds = Stream.of(run.input().files(), run.working().files(), run.output().files())
        .flatMap(List::stream).map(Types.Attachment::uploadId).collect(Collectors.toSet());
    var dangling = Sets.difference(new HashSet<>(refs), attachedIds);
    if (!dangling.isEmpty())
      throw new ValidationException("Rendered attachments not attached to the run: " + dangling);
  }

  /// Record the human's answer to `request`: the response event carries `inResponseTo`, an optional transition
  /// applies atomically, file answers are claimed onto the run's working files, and the wait clears.
  @Transactional
  public Event answerRequest(Agent agent, Event request, Payload response, @Nullable String transitionsTo) {
    var run = resolveRun(agent, request.runId());
    if (!(response instanceof Payload.ApprovalDecided || response instanceof Payload.ElicitationProvided
        || response instanceof Payload.ElicitationDeclined))
      throw new IllegalArgumentException("Not a response payload: " + response.type());
    // no open wait → 409 — the in-txn guard that makes a concurrent double-answer lose (mirrors openRequest's)
    if (run.waitingSince() == null)
      throw new ConflictException("Run %s has no open request".formatted(run.id()));
    final List<Attachment> attachments = (response instanceof Payload.ElicitationProvided p) ? p.addAttachments()
        : List.of();
    final var working = new WorkingPatch(Types.MetadataPatch.empty(), attachments);
    var step = agent.currentStepOf(run);
    var target = resolveTransition(agent, run, step, transitionsTo);
    var event = Event.of(run.projectId(), run.agentId(), run.id(), Types.Actor.HUMAN,
        step.owner(), response).withInResponseTo(request.id());
    var recorded = recordEvent(target == null ? event : event.movedTo(target));
    claimAttachments(run, attachments, recorded.id());
    updateRun(run, working, OutputPatch.empty(), target, List.of(), Types.Actor.HUMAN, null);
    return recorded;
  }

  /// Record a `startRuns` call that waits, and open the run's wait for the runs it started.
  @Transactional
  public Event openJoin(Agent agent, ObjectId runId, Payload.RunsStarted started) {
    var strategy = Objects.requireNonNull(started.joinStrategy(), "A join needs a wait strategy");
    var run = resolveRun(agent, runId);
    var step = agent.currentStepOf(run);
    var recorded = recordEvent(Event.of(run.projectId(), run.agentId(), run.id(),
        Types.Actor.AGENT, step.owner(), started));
    var join = new Run.Join(recorded.id(), started.agentId(), strategy, started.runIds());
    runRepository.save(run.withJoin(join));
    return recorded;
  }

  /// Record `joined` on the run, keep `childOutputs` on it and close its wait. Empty when that wait is no longer
  /// open, so of two closers of one wait the second changes nothing.
  ///
  /// @param childOutputs The waited-for runs' outputs, their files new uploads that the run then owns.
  @Transactional
  public Optional<Event> closeJoin(ObjectId runId, Payload.RunsJoined joined, List<Run.ChildOutput> childOutputs) {
    var run = runRepository.findByIdThrow(runId);
    return switch (run.join()) {
      case Run.Join j when j.startedEventId().equals(joined.startedEventId()) -> {
        // recorded on a CANCELLED run too, so a resume reads the results
        var recorded = recordEvent(Event.of(run.projectId(), run.agentId(), run.id(),
            Types.Actor.PLATFORM, Types.Actor.PLATFORM, joined));
        var owner = new Owner.Run(run.id(), recorded.id());
        childOutputs.stream().flatMap(c -> c.output().files().stream())
            .forEach(a -> uploadClaimService.claim(a.uploadId(), owner));
        // added to those of earlier waits
        var allChildOutputs = Stream.concat(run.childOutputs().stream(), childOutputs.stream()).toList();
        runRepository.save(run.withJoin(null).withChildOutputs(allChildOutputs));
        yield Optional.of(recorded);
      }
      case null, default -> Optional.empty();
    };
  }

  /// Load the explicit run (tenant + agent scoped) — every ingest names one (created via
  /// `POST /runs`); an unknown id 404s rather than forking a new case.
  private Run resolveRun(Agent agent, ObjectId runId) {
    return runRepository.findByIdAndAgentId(runId, agent.id())
        .orElseThrow(() -> new ResourceNotFoundException("Unknown run: " + runId));
  }

  /// Resolve + validate the requested transition against the run's current [Step]; null when the event
  /// doesn't transition.
  private @Nullable Step resolveTransition(Agent agent, Run run, Step step,
      @Nullable String targetStepId) {
    // enforced here, not on the pure step graph, so it is atomic with the run's read+write — a compare-and-swap
    // on `currentStepId`, not static validation
    return switch (targetStepId) {
      case null -> null;
      // finished is authoritative on status — no state change even if the table declares an edge out
      case String _ when run.finished() -> {
        throw new ConflictException("Run %s is finished; state can no longer change".formatted(run.id()));
      }
      case String _ when !step.allows(targetStepId) -> {
        throw new ConflictException("No declared transition %s → %s in agent %s".formatted(run.currentStepId(),
            targetStepId, agent.name()));
      }
      default -> agent.steps().stepOf(targetStepId);
    };
  }

  /// Append an event to the immutable log and publish it — the single insert path, so every durable event
  /// publishes exactly once (per event, not per ingest: a terminal transition records two).
  private Event recordEvent(Event event) {
    var recorded = eventRepository.insert(event);
    // in-txn: defers to after-commit, dies with a rollback; outside one, `fallbackExecution` delivers it
    publisher.publishEvent(new AppEvents.HitlEventRecorded(recorded));
    return recorded;
  }

  /// Claim each upload `files` brings to the run inside the ingest txn (deadline cleared + back-refs stamped),
  /// so a bad id rolls the whole event back.
  private void claimAttachments(Run run, List<Attachment> files, ObjectId eventId) {
    // a file moved between working and output keeps its upload id and the claim it already has
    var onRun = new RunFiles(run.working().files(), run.output().files()).uploadIds();
    var owner = new Owner.Run(run.id(), eventId);
    files.stream().map(Types.Attachment::uploadId).distinct()
        .filter(id -> !onRun.contains(id))
        .forEach(id -> uploadClaimService.claim(id, owner));
  }

  /// Apply the event's working and output patches, optional transition, checklist ticks, and
  /// request/response wait to the live run, persisting the result.
  private void updateRun(Run run, WorkingPatch working, OutputPatch output, @Nullable Step target,
      List<ChecklistTick> ticks, Types.Actor source, @Nullable Instant waitingSince) {

    final var runB = Records.update(run);

    if (target instanceof Step to) {
      runB.with(to.id(), Run::withCurrentStepId);
      closeRunIfTerminal(run, to);
      if (to.terminal())
        runB.with(mkStopReason(to), Run::withStopReason); // null (a DONE close) is skipped — nothing to explain
    }

    // status + waitingSince are applied directly below — both carry a resolved value (waitingSince
    // null = "clear"), which the null-skipping builder would swallow.
    var status = switch (run.status()) {
      case DONE, CANCELLED, ERROR -> run.status(); // sticky — a later metadata-only event must not reopen
      case RUNNING, WAITING -> switch (target) {
        case Step to when to.terminal() -> Run.Status.DONE;
        // no transition (or a non-terminal one): WAITING exactly while a request is open
        case null, default -> waitingSince != null ? Run.Status.WAITING : Run.Status.RUNNING;
      };
    };

    // the target's checklist materialises before ticks apply, so one action can enter a step and tick it
    var checklist = target == null ? run.checklist() : mkEnteredChecklist(run.checklist(), target);
    var before = new RunFiles(run.working().files(), run.output().files());
    var added = new RunFiles(working.addFiles(), output.addFiles());
    checkOutputNames(run, source, working.addFiles());
    var files = before.removeOutputFiles(output.removeFiles()).addFiles(added);
    // an upload that was on the run or in the patch and is in neither area now was removed or displaced: release
    // its claim
    var offered = Sets.union(before.uploadIds(), added.uploadIds());
    Sets.difference(offered, files.uploadIds()).forEach(uploadClaimService::release);
    var working1 = new Working(working.data().applyTo(run.working().data()), files.working());
    var outputText = Objects.requireNonNullElse(output.text(), run.output().text());
    var output1 = new RunData(output.data().applyTo(run.output().data()), files.output(), outputText);
    final var run1 = runB
        .with(working1, Run::withWorking)
        .with(output1, Run::withOutput)
        .with(applyTicks(checklist, ticks, source), Run::withChecklist) // source is who ticks, stamped inside
        .build()
        .withStatus(status)
        .withWaitingSince(waitingSince);
    runRepository.save(run1);
  }

  /// Refuse a working file from anyone but the agent that takes the name of a published file: only the agent
  /// writes output.
  private static void checkOutputNames(Run run, Types.Actor source, List<Attachment> added) {
    // the agent may take a published file back into working
    if (source != Types.Actor.AGENT) {
      var published = run.output().files().stream().map(Types.Attachment::label).toList();
      added.stream().map(Types.Attachment::label).filter(published::contains).findFirst().ifPresent(name -> {
        throw new ValidationException("%s is already an output file of this run; rename your file".formatted(name));
      });
    }
  }

  /// Check the ticked items — (stepId, index) into the run's entered checklist map — stamping who/when.
  /// One-way: there is no untick; a tick outside any entered list rejects, rolling the event back.
  private Map<String, List<RunChecklistItem>> applyTicks(Map<String, List<RunChecklistItem>> current,
      List<ChecklistTick> ticks, Types.Actor source) {
    if (ticks.isEmpty())
      return current;
    var bad = ticks.stream()
        .filter(t -> t.index() < 0 || t.index() >= current.getOrDefault(t.stepId(), List.of()).size())
        .toList();
    if (!bad.isEmpty())
      throw new ValidationException("Ticks outside the run's entered checklists: " + bad);
    // build the new map
    return current.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
        e -> IntStream.range(0, e.getValue().size())
            .mapToObj(i -> {
              var tick = ticks.contains(new ChecklistTick(e.getKey(), i));
              return switch (e.getValue().get(i)) {
                case RunChecklistItem item when tick && !item.checked() ->
                  // already-checked keeps its first stamp — the guard above skips the write
                  new RunChecklistItem(item.label(), true, source, clock.instant());
                case RunChecklistItem item -> item;
              };
            })
            .toList()));
  }

  /// The `run_stopped(DONE)` lifecycle event on terminal entry — stamps the closing step and its group
  /// (the business outcome); reached from the ingest path and remap. Halts go through [#stopRun] instead.
  private void closeRunIfTerminal(Run run, Step to) {
    if (to.terminal())
      recordEvent(Event.mkRunStopped(run.projectId(), run.agentId(), run.id(),
          new Payload.RunStopped(Run.Status.DONE, to.id(), to.group(), mkStopReason(to))));
  }

  /// Why the close happened — only a FAILED-group close explains itself; every other close carries none.
  private static @Nullable String mkStopReason(Step to) {
    return switch (to.group()) {
      case FAILED -> "Run ended on failure step: %s".formatted(to.label());
      case READY, IN_PROGRESS, COMPLETE -> null;
    };
  }
}
