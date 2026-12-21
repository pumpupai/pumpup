package pumpup.domain.run;

import module java.base;
import com.pumpup.jrpc.api.RpcUnion;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.project.Agent;
import pumpup.domain.project.Project;
import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.data.Form;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.RunTypes.Working;

import static pumpup.common.Utils.toNonNull;

/// One run/case of a [Agent]. Holds its three data areas (input, working, output), current state, and routing
/// info; state and data change only as a side effect of appending an [Event]. Indexes: see the _0001, _0005 and _0031
/// migrations.
/// A `runtime: RuntimeInfo(sandboxImage)` component is the intended home for per-run provenance once evals
/// need it (pumpupai/monorepo#120/#121); until then `DockerRunExecBackend` only logs the image ref per call.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param projectId The agent's [Project], copied at create; an agent never moves, so it cannot go stale.
/// @param agentId Pinned agent version this run runs under.
/// @param name Human-readable case name, immutable after creation.
/// @param currentStepId Current step in the agent's state machine.
/// @param input What the run was started with; set by `run_created` and never written again.
/// @param working The agent's own data and files, plus what people submit (answers' files, `runs.submitData`).
/// @param output What the agent published as the result; empty until it publishes.
/// @param status What the run is doing right now (the step is *where* it is): RUNNING, WAITING (a request is
///        open on a human), DONE (terminal step entered — the business outcome is that step's group), CANCELLED
///        (human halt), or ERROR (retry exhaustion).
/// @param waitingSince When a request opened the wait on a human; survives a halt. Powers the SLA clock +
///        oldest-first ordering.
/// @param stopReason Why the run halted or failed (cancel message / exhaustion error / failure-step note);
///        null otherwise.
/// @param autoResume Set when the system stopped the run for an unauthorized MCP connection, so the reconnect
///        resumes it; any resume clears it.
/// @param assigneeId Reserved for the routing/assignment engine (unbuilt) — not yet read or written.
/// @param checklist Advisory checklist state keyed by step id — an entry materialises (label snapshots) when
///        the run first enters the step; ticks ride `action` events.
/// @param origin How the run was started — the trigger surface, the webhook's idempotency key, if any, and the
///        runs above an agent-started run.
/// @param join The runs this run waits for, from a `startRuns` call with a wait; null when it waits for none.
/// @param childOutputs The outputs of the runs it waited for, one per run, with its own copies of their files.
@With
@Document
public record Run(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull ObjectId projectId,
    @NotNull ObjectId agentId,
    @NotNull @NotBlank String name,
    @NotNull @NotBlank String currentStepId,
    @NotNull RunData input,
    @NotNull Working working,
    @NotNull RunData output,
    @NotNull Status status,
    @Nullable Instant waitingSince,
    @Nullable String stopReason,
    boolean autoResume,
    @Nullable ObjectId assigneeId,
    @NotNull Map<String, List<RunTypes.RunChecklistItem>> checklist,
    @NotNull Origin origin,
    @Nullable Join join,
    @NotNull List<ChildOutput> childOutputs) implements PUDocument {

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

  /// Fresh run — RUNNING with its `input`, empty working and output, not waiting, no assignee; the initial
  /// step's checklist is materialised by `RunService.createRun`. `id` null → Mongo fills on insert.
  public static Run create(ObjectId projectId, ObjectId agentId, String name, String initialStep,
      RunData input, Origin origin) {
    // id null until first save (entity pattern)
    return new Run(toNonNull(null), PUDocMeta.empty(), projectId, agentId, name, initialStep,
        input, Working.empty(), RunData.empty(), Status.RUNNING, null, null, false, null, Map.of(), origin, null,
        List.of());
  }

  /// Sticky end states — DONE (terminal-step entry) or a halt (CANCELLED / ERROR). No further
  /// transitions, requests, or answers; halts are resumable via `resumeRun`.
  public boolean finished() {
    return switch (status) {
      case DONE, CANCELLED, ERROR -> true;
      case RUNNING, WAITING -> false;
    };
  }

  /// The states a run can be in — the execution axis only; the business outcome of a DONE run is its
  /// terminal step's group. A live run is WAITING exactly while `waitingSince` is set — a halt keeps it,
  /// so a resume lands back on the gate; DONE / CANCELLED / ERROR are sticky (see [#finished]).
  public enum Status {
    RUNNING,
    WAITING,
    DONE,
    CANCELLED,
    ERROR
  }

  /// One run above an agent-started run in its call stack, with the agent definition it runs under.
  public record Parent(@NotNull ObjectId runId, @NotNull ObjectId agentId) {
  }

  /// Is the run waiting for runs it started? It then stays RUNNING but takes no turn until `runs_joined`.
  public boolean waitsForRuns() {
    return join != null;
  }

  /// An open wait of this run for runs it started.
  ///
  /// @param startedEventId The `runs_started` event of the call that waits.
  /// @param agentId The agent of those runs; one call starts runs of one agent.
  /// @param strategy When the wait ends.
  /// @param runIds The runs it waits for.
  public record Join(@NotNull ObjectId startedEventId, @NotNull ObjectId agentId, @NotNull JoinStrategy strategy,
      @NotNull List<ObjectId> runIds) {
  }

  /// The output of one run this run waited for.
  ///
  /// @param runId The run waited for.
  /// @param output Its output; the files are this run's own copies, as an upload has one owner.
  public record ChildOutput(@NotNull ObjectId runId, @NotNull RunData output) {
  }

  /// When a wait for runs ends, after the joiners of JEP 543. A success is DONE on a step not in the FAILED group.
  public enum JoinStrategy {
    /// When every run has stopped; failures included.
    ALL,
    /// At the first failure, or when every run has succeeded; the live rest are cancelled.
    ALL_SUCCESSFUL,
    /// At the first success, or when every run has failed; the live rest are cancelled.
    ANY_SUCCESSFUL
  }

  /// Run provenance: which trigger surface started the run. Travels on the wire as-is.
  @RpcUnion
  public sealed interface Origin {
    /// The call stack of an agent-started run, nearest parent first; empty for every other origin.
    default List<Parent> parents() {
      return List.of();
    }

    /// The run that started this one, if an agent did.
    default Optional<Parent> findParent() {
      return parents().stream().findFirst();
    }

    /// A person or assistant starting the run by hand (SPA / MCP / seeder).
    record ManualOrigin() implements Origin {
    }

    /// The agent's schedule firing.
    record ScheduleOrigin() implements Origin {
    }

    /// A call to the agent's inbound webhook.
    ///
    /// @param idempotencyKey The caller's `Idempotency-Key`, unique per agent; null when it sent none.
    record WebhookOrigin(@Nullable String idempotencyKey) implements Origin {
    }

    /// Another run's agent starting this one.
    ///
    /// @param parents The run that started this one in front of its own parents.
    record AgentOrigin(@NotNull List<Parent> parents) implements Origin {
    }

    /// Someone submitting one of the project's forms: a member in the project, or anyone through its public link.
    ///
    /// @param formId The project [Form] submitted; kept after the form is deleted.
    /// @param publicLink Whether it came through the form's public link, from someone outside the org.
    record FormOrigin(@NotNull ObjectId formId, boolean publicLink) implements Origin {
    }
  }
}
