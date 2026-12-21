package pumpup.domain.project;

import module java.base;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.ProjectTypes.Summary;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run;

import static pumpup.common.Utils.toNonNull;

/// An agent definition — root aggregate grouping events around an ops-team theme. Mutable in place:
/// runs read the live definition, so edits are validated against live runs rather than frozen.
/// Its step graph lives in [ProjectTypes]. Indexes: see the _0001, _0005 and _0031 migrations.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param projectId The [Project] this agent belongs to; set at create and never changed.
/// @param name Display name — the one identifier, case-insensitively unique within its project.
/// @param instructions Agent-wide markdown the hosted agent reads; `""` when unset.
/// @param steps Ordered steps (Kanban columns) with per-step owner, exits, instructions and checklist.
/// @param metadata Operator-set bag of arbitrary BSON the agent reads as context; empty when unset.
/// @param files Named file blobs (claimed uploads) the agent reads as context.
/// @param schedule Optional recurrence that creates runs on a cron; null = no schedule.
/// @param mcpTools MCP tool names (`<label>_<tool>`) its runs declare from the first call; not agent context.
/// @param webhookToken The random UUIDv4 in its webhook URL `/api/webhooks/trigger/<id>/<token>`; null while the
///        webhook is off. Not agent context.
/// @param webhookAuth How a call to that URL authenticates; not agent context.
/// @param version Bumped on every definition change — the agent's context-staleness signal.
/// @param summary What the agent does, for the Playbook. A write does not move `version`.
@With
@Document
public record Agent(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull ObjectId projectId,
    @NotNull @NotBlank String name,
    @NotNull String instructions,
    @NotNull @Valid Steps steps,
    @NotNull org.bson.Document metadata,
    @NotNull List<Attachment> files,
    @Nullable @Valid Schedule schedule,
    @NotNull SequencedSet<String> mcpTools,
    @Nullable UUID webhookToken,
    @NotNull @Valid WebhookAuth webhookAuth,
    int version,
    @NotNull Summary summary) implements PUDocument {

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

  /// Fresh user-authored agent in `projectId` with the default step graph, unscheduled, its webhook off on the API
  /// key, at
  /// version 1. `id` and audit populated by Spring on first save.
  public static Agent create(ObjectId projectId, String name) {
    // id null until first save (entity pattern)
    return new Agent(toNonNull(null), PUDocMeta.empty(), projectId, name, "", Steps.mkDefault(),
        new org.bson.Document(), List.of(), null, new LinkedHashSet<>(), null, new WebhookAuth.ApiKey(), 1,
        ProjectTypes.Summary.NONE);
  }

  /// A "General" agent for ad-hoc work (no longer provisioned) — the default graph with per-step
  /// instructions that point the agent at the run's input text.
  public static Agent mkGeneral(ObjectId projectId) {
    var defaults = Steps.mkDefault();
    var steps = defaults.steps().stream().map(s -> {
      var instructions = switch (s.group()) {
        case READY -> "Read the request in the run's input text and move the run to In Progress.";
        case IN_PROGRESS -> "Do the work the run's input text asks for. Record progress and results as actions; "
            + "ask a person for information or approval when you need it. Move the run to Complete, "
            + "or to Error if the work cannot be done.";
        case COMPLETE, FAILED -> "";
      };
      return new Step(s.id(), s.label(), s.owner(), s.group(), s.exitIds(), instructions, s.checklist());
    }).toList();
    return create(projectId, GENERAL_NAME)
        .withInstructions(GENERAL_INSTRUCTIONS)
        .withSteps(new Steps(defaults.initialStepId(), steps));
  }

  public static final String GENERAL_NAME = "General";
  static final String GENERAL_INSTRUCTIONS = """
      General-purpose agent for ad-hoc work. Each run's task is its input text; there is no fixed \
      procedure beyond the steps.""";

  /// The [Step] `run` is currently on; throws if its id is undeclared.
  public Step currentStepOf(Run run) {
    return steps.stepOf(run.currentStepId());
  }

  /// Next revision — for the writes the agent's cached context is built from (name, instructions,
  /// steps, metadata, files). The schedule, MCP tool list and webhook aren't, so they don't move it.
  public Agent bumpVersion() {
    return withVersion(version + 1);
  }
}
