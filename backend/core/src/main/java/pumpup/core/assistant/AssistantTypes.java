package pumpup.core.assistant;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;
import org.bson.Document;
import org.bson.types.ObjectId;

import pumpup.core.hitl.AuthoringService.TextFile;
import pumpup.domain.project.ProjectTypes;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event;
import pumpup.domain.run.RunTypes;
import pumpup.domain.project.Project;
import pumpup.domain.run.Run;

/// The assistant's tool arguments and results: thin request envelopes (names, ids, metadata) wrapping
/// the domain HITL value types, plus read projections over projects, agents, runs and events. camelCase JSON
/// (Jackson default); the wrapped [RunTypes] travel unannotated. Omitted collection fields default to
/// empty (global config).
public final class AssistantTypes {
  private AssistantTypes() {
  }

  /// Atomic metadata mutation: `set` overwrites, `setOnce` writes only when absent, `unset` removes.
  public record MetadataPatchDto(
      @Nullable Map<String, Object> set,
      @Nullable Map<String, Object> setOnce,
      @Nullable List<String> unset) {
  }

  /// One project in full: the instructions, metadata bag, file names and bound MCP connection ids its agents
  /// share, the version staleness signal, and its agents by id and name.
  public record ProjectDetailResponse(
      ObjectId id,
      String name,
      String icon,
      String instructions,
      Map<String, Object> metadata,
      List<String> files,
      Set<ObjectId> mcpConnections,
      int version,
      List<AgentRef> agents) {
  }

  /// An agent's id and name.
  public record AgentRef(ObjectId id, String name) {
  }

  /// Project partial update — null leaves a field unchanged.
  public record UpdateProjectRequest(@Nullable String name,
      @Nullable @Pattern(regexp = Project.ICON_PATTERN) String icon) {
    /// At least one change.
    @JsonIgnore
    @AssertTrue(message = "at least one of name or icon is required")
    public boolean isAnyChangePresent() {
      return name != null || icon != null;
    }
  }

  /// One run file with a signed link to download it.
  public record RunFile(ObjectId id, String name, String url, String contentType, long size) {
  }

  /// A run's output or input: its text (markdown, `""` = none), key-value data and files.
  public record RunDataDto(String text, Document data, List<RunFile> files) {
  }

  /// A run's working state: the agent's own key-value data and files.
  public record WorkingDataDto(Document data, List<RunFile> files) {
  }

  /// One run — the materialized case state, output first; `working` is null unless asked for. `waitingSince`
  /// is set while the run waits on a person; a halt keeps it.
  public record RunResponse(
      ObjectId id,
      ObjectId projectId,
      ObjectId agentId,
      String name,
      String currentStepId,
      Run.Status status,
      @Nullable Instant waitingSince,
      RunDataDto output,
      RunDataDto input,
      @Nullable WorkingDataDto working) {
  }

  /// One row of a run list — the run's state, the start of its output text (ending in `…` when cut), its
  /// output data and how many output files it has.
  public record RunSummary(
      ObjectId id,
      ObjectId projectId,
      ObjectId agentId,
      String name,
      String currentStepId,
      Run.Status status,
      @Nullable Instant waitingSince,
      String outputText,
      Document outputData,
      int outputFileCount) {
  }

  /// The run list projection.
  public record RunListResponse(List<RunSummary> items) {
  }

  /// A pending (unanswered) HITL request on the run — poll it by `requestId`.
  public record OpenRequestDto(
      ObjectId requestId,
      Event.EventType eventType,
      String summary,
      Instant requestedAt) {
  }

  /// A run's id, agent and name.
  public record RunRef(ObjectId id, ObjectId agentId, String name) {
  }

  /// Run detail — the materialized run plus its open (unanswered) requests, the run that started it (null for a
  /// top-level run or a deleted parent) and how many runs it started.
  public record RunDetailResponse(RunResponse run, List<OpenRequestDto> openRequests, @Nullable RunRef parent,
      long childCount) {
  }

  /// One event in a run's history — mirrors [Event]'s public fields (minus tenant/audit meta);
  /// governed data (metadata patch + attachments) rides inside the typed `payload`.
  public record EventRow(
      ObjectId id,
      ObjectId runId,
      ObjectId projectId,
      ObjectId agentId,
      Event.EventType eventType,
      Instant timestamp,
      Types.Actor source,
      Types.Actor owner,
      @Nullable ObjectId inResponseTo,
      @Nullable String transitionTo,
      @Nullable String transitionToLabel,
      Event.Payload payload) {
  }

  /// Run event tail — one ascending page; pass `nextCursor` back to resume. An empty `items` echoes
  /// the inbound cursor.
  public record RunEventsResponse(List<EventRow> items, @Nullable ObjectId nextCursor) {
  }

  /// One request event in full; `pending` is false once someone has answered it. `files` are the run files
  /// it refers to, each with a signed link.
  public record RequestDetailResponse(EventRow request, boolean pending, List<RunFile> files) {
  }

  /// The runs a bulk cancel cancelled (a run already finished keeps its status), and the ids it skipped.
  public record CancelRunsResponse(List<RunSummary> cancelled, List<SkippedRun> skipped) {
  }

  /// A run id a bulk cancel skipped, with why.
  public record SkippedRun(String runId, String why) {
  }

  /// Run create — a named case in the agent's initial state, with its input: case fields, the request
  /// for this run, and text files.
  public record CreateRunRequest(
      @NotBlank @Schema(description = "Human-readable case name", example = "Claim C-1029") String name,
      @Nullable Map<String, Object> data,
      @Nullable String text,
      @NotNull List<@Valid TextFile> files) {
  }

  /// Agent create — `name` is case-insensitively unique within its project; `@Valid` fires the graph's own
  /// structural rules.
  public record CreateAgentRequest(
      @NotBlank String name,
      @NotBlank String instructions,
      @NotNull @Valid ProjectTypes.Steps steps,
      @Nullable Map<String, Object> metadata,
      @NotNull List<@Valid TextFile> files) {
  }

  /// Agent rename.
  public record UpdateAgentRequest(@NotBlank String name) {
  }

  /// Steps replace — `@Valid` fires the graph's own structural rules ahead of the service's
  /// live-run strand check; `remap` names, per stranded step id, the replacement step its runs move onto.
  public record UpdateStepsRequest(@NotNull @Valid ProjectTypes.Steps steps,
      @Nullable Map<String, String> remap) {
  }

  /// Schedule replace — the whole schedule, or null to remove it; `nextFireAt` is derived server-side.
  public record UpdateScheduleRequest(@Valid ProjectTypes.@Nullable Schedule schedule) {
  }

  /// One agent — `id` is what run create references; includes its project, the agent
  /// instructions, step graph, operator-set metadata bag, file names, run schedule (null = none) and the
  /// version staleness signal.
  public record AgentResponse(
      ObjectId id,
      ObjectId projectId,
      @Schema(description = "Display name — case-insensitively unique within its project", example = "Claims Refund v1") String name,
      String instructions,
      ProjectTypes.Steps steps,
      Map<String, Object> metadata,
      List<String> files,
      ProjectTypes.@Nullable Schedule schedule,
      int version) {
  }

  /// The id of the project, agent or form a write created, changed or deleted.
  public record IdResponse(ObjectId id) {
  }
}
