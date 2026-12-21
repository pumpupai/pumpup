package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.bson.Document;
import org.bson.types.ObjectId;

import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.domain.project.Project;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.Field;
import pumpup.io.rpc.dto.AgentDto.AgentRow;

/// DTOs for the `projects.*` procedures. The name and icon rules are on [Project].
public final class ProjectDto {
  private ProjectDto() {
  }

  /// One project with its agents; `icon` is a Lucide icon name. `owners` and `members` are user ids.
  public record ProjectRow(ObjectId id, String name, String icon, Set<ObjectId> owners, Set<ObjectId> members,
      List<AgentRow> agents) {
  }

  /// Full project view: the owner and member user ids, the instructions, metadata bag, scratch pad, context files and
  /// bound connection ids its agents share, `version` (the hosted agent's context-staleness signal), its agents, its
  /// forms and its tables, and `summary`, what it does for the Playbook (`""` until first written).
  public record ProjectDetail(ObjectId id, String name, String icon, Set<ObjectId> owners, Set<ObjectId> members,
      String instructions, Document metadata, Document scratchPad, List<Attachment> files,
      Set<ObjectId> mcpConnections, int version, List<AgentRow> agents, List<FormRow> forms,
      List<TableSummary> tables, String summary) {
  }

  /// One project form: the agent a submission starts a run of, its questions, and its public link token (null = none).
  public record FormRow(ObjectId id, ObjectId agentId, String name, String description, List<Field> fields,
      @Nullable UUID publicToken) {
  }

  /// One project table: what a row is, its key field, and the field names seen in its rows, first seen first.
  public record TableSummary(ObjectId id, String name, String description, String keyField, List<String> fields) {
  }

  /// Input of `projects.tableRows`: null `page` is 0 (0-based), null `pageSize` the default.
  public record TableRowsInput(
      @NotNull ObjectId tableId,
      @Nullable @PositiveOrZero Integer page,
      @Nullable @Min(1) @Max(200) Integer pageSize) {
  }

  /// Input of `projects.results`: the optional agent and `[from, to)` filters, and the 0-based `page`.
  public record ResultsInput(
      @NotNull ObjectId projectId,
      @Nullable ObjectId agentId,
      @Nullable Instant from,
      @Nullable Instant to,
      @PositiveOrZero int page) {
  }

  /// One published file: the resolved upload under its run label, and the agent, run and time of its publish.
  public record ResultRow(ResolvedUpload file, String label, ObjectId agentId, String agentName, ObjectId runId,
      String runName, Instant publishedAt) {
  }

  /// One page of published files, newest publish first; `total` counts publishes, not files, for the pager.
  public record ResultsPage(List<ResultRow> items, long total) {
  }

  /// Input of `projects.setFormPublic`.
  public record FormPublicInput(@NotNull ObjectId formId, boolean publicLink) {
  }

  /// Output of `projects.list`.
  public record ProjectListResult(List<ProjectRow> items) {
  }

  /// One project in the admin's takeover list: its owners' ids and their names.
  public record ProjectAdminRow(ObjectId id, String name, String icon, Set<ObjectId> owners, List<String> ownerNames) {
  }

  /// Output of `projects.listAll`: every project in the org.
  public record ProjectAdminListResult(List<ProjectAdminRow> items) {
  }

  /// Input for `projects.create`; the project starts with the default icon.
  public record ProjectCreateInput(@NotBlank String name) {
  }

  /// Input for `projects.update` — null leaves a part unchanged.
  public record ProjectUpdateInput(@NotNull ObjectId id, @Nullable String name, @Nullable String icon) {
  }

  /// Input for `projects.attachFiles` — uploads to claim as project context files.
  public record ProjectAttachFilesInput(ObjectId id, @NotEmpty List<Attachment> files) {
  }

  /// Input for `projects.detachFile` — the upload re-orphans and the sweep deletes it.
  public record ProjectDetachFileInput(ObjectId id, ObjectId uploadId) {
  }

  /// Input for `projects.updateMembers` — the whole new member set; the owners stay members when left out.
  public record ProjectMembersInput(@NotNull ObjectId id, @NotNull Set<ObjectId> members) {
  }

  /// Input for `projects.addConnection` and `projects.removeConnection` — one connection on the project.
  public record ProjectConnectionInput(@NotNull ObjectId id, @NotNull ObjectId connectionId) {
  }

  /// Input for `projects.updateOwners` — the whole new owner set.
  public record ProjectOwnersInput(@NotNull ObjectId id, @NotEmpty Set<ObjectId> owners) {
  }

  /// One org user, for the project's member list and its picker.
  public record UserRow(ObjectId id, String name, String email) {
  }

  /// Output of `projects.listMembers` and `projects.listCandidates`.
  public record UserListResult(List<UserRow> items) {
  }
}
