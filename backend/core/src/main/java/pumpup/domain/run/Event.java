package pumpup.domain.run;

import module java.base;
import com.pumpup.jrpc.api.RpcUnion;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotNull;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.project.Project;
import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.RunTypes.*;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.run.RunTypes.Field.FileField;

import static pumpup.common.Utils.toNonNull;

/// Append-only HITL event — the legal record of what happened on a [Run].
/// A tenant-scoped [PUDocument] in the regular `event` collection; never updated, never deleted.
///
/// @param id Mongo-assigned; null at factory time so Spring fills id + audit on insert.
/// @param doc Tenant + audit meta, embedded flat via `@Unwrapped`.
/// @param timestamp Server-set occurrence time (the legal "when") — stamped on insert from the app clock,
///        so identical to `audit.createdAt`; a plain field, not indexed.
/// @param runId Run this event belongs to; the per-run timeline index lives here.
/// @param projectId The agent's [Project], copied from the run.
/// @param agentId Owning agent.
/// @param eventType Derived from `payload.type()`; enables `?types=…` polling.
/// @param source Who fired the event (agent / human / platform).
/// @param owner Whose state the event occurred in (the current state's owner), snapshotted at ingest.
/// @param inResponseTo On a response event, the request event's id it answers (e.g. `approval_decided` →
///        `approval_requested`).
/// @param transitionTo Step id the run moved into — the agent's target, or the initial step on `run_created`;
///        null when the event doesn't transition.
/// @param transitionToLabel That step's label, snapshotted so the timeline still reads after a rename or
///        delete. The step a run *left* is the previous transition's `transitionTo`, so it isn't stored twice.
/// @param payload Type-specific event body — governed data lives here, not on the event.
@With
@org.springframework.data.mongodb.core.mapping.Document
public record Event(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @CreatedDate @NotNull Instant timestamp,
    @NotNull ObjectId runId,
    @NotNull ObjectId projectId,
    @NotNull ObjectId agentId,
    @NotNull EventType eventType,
    @NotNull Types.Actor source,
    @NotNull Types.Actor owner,
    @Nullable ObjectId inResponseTo,
    @Nullable String transitionTo,
    @Nullable String transitionToLabel,
    @NotNull Payload payload) implements PUDocument {

  @Override
  public boolean equals(Object o) {
    return idEquals(o);
  }

  @Override
  public int hashCode() {
    return idHashCode();
  }

  @Override
  public String toString() {
    return idToString();
  }

  /// Canonical unpersisted event: `id`/audit/`timestamp` are framework-filled on insert, `eventType` is
  /// derived from `payload`. Use `@With` for `inResponseTo`, [#movedTo] for a transition.
  public static Event of(ObjectId projectId, ObjectId agentId, ObjectId runId,
      Types.Actor source, Types.Actor owner, Payload payload) {
    // id/timestamp null until first save (entity pattern)
    return new Event(toNonNull(null), PUDocMeta.empty(), toNonNull(null), runId, projectId, agentId,
        payload.type(), source, owner, null, null, null, payload);
  }

  /// Lifecycle event: run opens into its initial step. Owner is PLATFORM (bookkeeping, not actor work);
  /// `input` is what the run was started with.
  public static Event mkRunCreated(ObjectId projectId, ObjectId agentId, ObjectId runId,
      Step initial, String name, RunData input) {
    return of(projectId, agentId, runId, Types.Actor.PLATFORM, Types.Actor.PLATFORM,
        new Payload.RunCreated(initial.id(), name, input))
        .movedTo(initial);
  }

  /// Lifecycle event: run stopped. DONE carries the terminal step + group; CANCELLED/ERROR carry the reason.
  /// Owner is PLATFORM; a terminal-entry transition is already recorded by the driving event.
  public static Event mkRunStopped(ObjectId projectId, ObjectId agentId, ObjectId runId,
      Payload.RunStopped payload) {
    return of(projectId, agentId, runId, Types.Actor.PLATFORM, Types.Actor.PLATFORM, payload);
  }

  /// Stamp the step this event moved the run into — id plus the label snapshot, always together.
  public Event movedTo(Step step) {
    return withTransitionTo(step.id()).withTransitionToLabel(step.label());
  }

  /// The user whose action this event records — decider / answerer / assignee — if any.
  public Optional<ObjectId> actorId() {
    return switch (payload) {
      case Payload.ApprovalDecided(_, AuthoritySnapshot(ObjectId subject, var _), _) -> Optional.of(subject);
      case Payload.ElicitationProvided(_, ObjectId by, _) -> Optional.of(by);
      case Payload.ElicitationDeclined(_, ObjectId by) -> Optional.of(by);
      case Payload.Assignment(ObjectId assignee) -> Optional.of(assignee);
      default -> Optional.empty();
    };
  }

  /// A HITL request's display summary — the one payload derivation the REST and RPC row
  /// projections share. Throws on a non-request event.
  public String requestSummary() {
    return switch (payload) {
      case Payload.ApprovalRequested ar -> ar.summary();
      case Payload.ElicitationRequested er -> er.summary();
      default -> throw new IllegalStateException("Not a request event: " + id);
    };
  }

  /// The upload ids a HITL request asks the human to look at. Throws on a non-request event.
  public List<ObjectId> requestAttachments() {
    return switch (payload) {
      case Payload.ApprovalRequested ar -> ar.attachments();
      case Payload.ElicitationRequested er -> er.attachments();
      default -> throw new IllegalStateException("Not a request event: " + id);
    };
  }

  /// Closed taxonomy — 10 agent-facing + 5 platform-emitted. [Payload#type()] is the source of truth.
  public enum EventType {
    APPROVAL_REQUESTED,
    APPROVAL_DECIDED,
    ELICITATION_REQUESTED,
    ELICITATION_PROVIDED,
    ELICITATION_DECLINED,
    ACTION,
    EXCEPTION,
    NOTE,
    RUNS_STARTED,
    RESULTS_PUBLISHED,
    RUNS_JOINED,
    TIMEOUT,
    ASSIGNMENT,
    RUN_CREATED,
    RUN_STOPPED;

    /// The HITL request arms — the event types a human response answers.
    public static final Set<EventType> REQUEST_TYPES = Set.of(APPROVAL_REQUESTED, ELICITATION_REQUESTED);
  }

  /// Type-specific event body. HITL arms carry structured [RunTypes] sub-records; `Action` /
  /// `ExceptionRaised` keep a raw [Document] detail bag (freeform agent context). `@RpcUnion` → TS
  /// discriminated union on the SPA wire (discriminator `type` = arm simple name).
  @RpcUnion
  public sealed interface Payload {
    // agent-facing
    /// Agent asks a human to sign off on an action — envelope (key-values + attachment refs) plus recommendation.
    record ApprovalRequested(String summary, Map<String, String> keyValueContext,
        List<ObjectId> attachments,
        @Nullable ApprovalRecommendation recommendation) implements Payload {
    }

    /// Human's approval response — outcome + authority snapshot + recommendation snapshot (override analytics).
    record ApprovalDecided(Outcome outcome, @Nullable AuthoritySnapshot authority,
        @Nullable ApprovalRecommendation recommendationSnapshot) implements Payload {
    }

    /// Agent asks a human for structured input via a per-request field form; envelope + per-field recommendation
    /// bids.
    record ElicitationRequested(String summary, Map<String, String> keyValueContext,
        List<ObjectId> attachments, List<Field> fields,
        List<FieldBid> recommendation) implements Payload {
    }

    /// Human's structured answers to an elicitation, keyed by field id; `addAttachments` is the file set
    /// the [FileField] answers contributed (claimed onto the run's working files).
    record ElicitationProvided(Map<String, Object> answers, ObjectId answeredBy,
        List<Attachment> addAttachments) implements Payload {
    }

    /// Human closed an elicitation without answering it (done another way); the run stays on its step and the
    /// agent reads the optional `note`.
    record ElicitationDeclined(@Nullable String note, ObjectId declinedBy) implements Payload {
    }

    /// The principled run-mutation event (agent or human): advances state (via the event's
    /// `transitionTo`), changes the run's working area (`working`) and its published output (`output`),
    /// and checks checklist items (`checklistTicks`) — the one event type that carries governed data.
    /// `detail` is freeform context.
    record Action(String description, Document detail, WorkingPatch working, OutputPatch output,
        List<ChecklistTick> checklistTicks) implements Payload {
    }

    /// Named to avoid the [java.lang.Exception] clash.
    record ExceptionRaised(String message, Document detail) implements Payload {
    }

    /// Pure timeline annotation — no transition or metadata patch; any source may emit one.
    ///
    /// @param notifyMembers the note is also sent to the project's members (the agent's `addNote` with notifyMembers)
    record Note(String message, boolean notifyMembers) implements Payload {
    }

    /// The hosted agent started runs of another agent of the project — one call, recorded on the calling run.
    /// `agentName`
    /// is a snapshot, so the timeline still reads after a rename or delete. `joinStrategy` null = the caller goes on.
    record RunsStarted(ObjectId agentId, String agentName, List<ObjectId> runIds,
        Run.@Nullable JoinStrategy joinStrategy) implements Payload {
    }

    /// The agent published files of the run to its project's Results page; each is a file on the run, by reference.
    record ResultsPublished(List<Attachment> files) implements Payload {
    }

    // platform-emitted
    /// The wait of the `runs_started` event `startedEventId` ended: one result per run that still exists.
    record RunsJoined(ObjectId startedEventId, Run.JoinStrategy strategy, List<ChildResult> results)
        implements
          Payload {
    }

    /// Scheduler-emitted SLA breach detected in the step of that id.
    record Timeout(String stepId) implements Payload {
    }

    /// Routing engine assigned the run to an approver.
    record Assignment(ObjectId assigneeId) implements Payload {
    }

    /// Lifecycle — run opened in its initial step, by id (the only path to create one). `name` is the
    /// case name and `input` what the run was started with; both immutable thereafter.
    record RunCreated(String initialStepId, String name, RunData input) implements Payload {
    }

    /// Lifecycle — run stopped; the only path to end a run. DONE = terminal entry: `stepId` + `stepGroup`
    /// are the closing step and its business outcome (denormalised — the step outlives later steps
    /// edits here). CANCELLED / ERROR = platform halt: the run keeps its step, so both stay null and
    /// `reason` says why.
    record RunStopped(Run.Status status, @Nullable String stepId,
        @Nullable StepGroup stepGroup, @Nullable String reason) implements Payload {
    }

    /// The event type this payload maps to; `Event.eventType` is derived from it.
    default EventType type() {
      return switch (this) {
        case ApprovalRequested _ -> EventType.APPROVAL_REQUESTED;
        case ApprovalDecided _ -> EventType.APPROVAL_DECIDED;
        case ElicitationRequested _ -> EventType.ELICITATION_REQUESTED;
        case ElicitationProvided _ -> EventType.ELICITATION_PROVIDED;
        case ElicitationDeclined _ -> EventType.ELICITATION_DECLINED;
        case Action _ -> EventType.ACTION;
        case ExceptionRaised _ -> EventType.EXCEPTION;
        case Note _ -> EventType.NOTE;
        case RunsStarted _ -> EventType.RUNS_STARTED;
        case ResultsPublished _ -> EventType.RESULTS_PUBLISHED;
        case RunsJoined _ -> EventType.RUNS_JOINED;
        case Timeout _ -> EventType.TIMEOUT;
        case Assignment _ -> EventType.ASSIGNMENT;
        case RunCreated _ -> EventType.RUN_CREATED;
        case RunStopped _ -> EventType.RUN_STOPPED;
      };
    }
  }

  /// The decider's authority context, frozen at decision time (never looked up live). Unpopulated for
  /// now — banked for when the user-side authority-tag model + enforcement land.
  ///
  /// @param subject Who decided.
  /// @param tags The decider's authority tags at decision time.
  public record AuthoritySnapshot(@Nullable ObjectId subject, Set<String> tags) {
  }

  /// How one waited-for run ended, as its parent reads it. A run the join cancelled reads CANCELLED.
  ///
  /// @param runId The run.
  /// @param name Its case name.
  /// @param status DONE, CANCELLED or ERROR.
  /// @param group The group of its closing step on DONE; null otherwise.
  /// @param stopReason Why it stopped, if it says.
  /// @param output What it published.
  public record ChildResult(ObjectId runId, String name, Run.Status status, @Nullable StepGroup group,
      @Nullable String stopReason, RunData output) {
  }

  /// One checklist tick riding an `action` — (stepId, index) into the run's entered checklist map;
  /// entered entries are snapshots, so the address is stable. Checking is one-way; advisory only.
  public record ChecklistTick(String stepId, int index) {
  }

  /// One change to a run's working area.
  ///
  /// @param data Patch of the working data.
  /// @param addFiles Files to add; a same-label file is replaced, and a file of that label leaves the output.
  public record WorkingPatch(MetadataPatch data, List<Attachment> addFiles) {
    public static WorkingPatch empty() {
      return new WorkingPatch(Types.MetadataPatch.empty(), List.of());
    }
  }

  /// One change to a run's published output.
  ///
  /// @param data Patch of the output data.
  /// @param addFiles Files to publish; a same-label file is replaced, and a file of that label leaves working.
  /// @param removeFiles Labels of published files to remove from the run; applied before `addFiles`.
  /// @param text null = unchanged, `""` = cleared, else replaces the whole text.
  public record OutputPatch(MetadataPatch data, List<Attachment> addFiles, List<String> removeFiles,
      @Nullable String text) {
    public static OutputPatch empty() {
      return new OutputPatch(Types.MetadataPatch.empty(), List.of(), List.of(), null);
    }
  }
}
