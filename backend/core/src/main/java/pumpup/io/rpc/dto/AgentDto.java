package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.pumpup.jrpc.api.RpcUnion;

import org.bson.Document;
import org.bson.types.ObjectId;

import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;
import pumpup.domain.project.WebhookAuth;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.RunChecklistItem;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.RunTypes.Working;
import pumpup.io.rpc.dto.HitlDto.QueueRow;

/// `runs.*` / `agents.*` procedure DTOs — the read-only HITL discovery surface, compiled into the FE's
/// generated RPC client by `jrpc-codegen`.
public final class AgentDto {
  private AgentDto() {
  }

  /// Input for `runs.list` — every filter optional; `parentRunId` lists the runs that run started.
  public record RunListInput(@Nullable ObjectId projectId, @Nullable ObjectId agentId, Run.@Nullable Status status,
      @Nullable ObjectId parentRunId) {
  }

  /// Input for `runs.create` — the SPA names the agent by id; `data`, `text` and `files` are the run's input
  /// (`files` are uploads the SPA stored first).
  public record RunCreateInput(ObjectId agentId, @NotBlank String name, Document data, String text,
      List<Attachment> files) {
  }

  /// Input for `runs.submitForm` — the form's answers keyed by field id, and the free-text notes (`""` = none).
  public record RunSubmitFormInput(ObjectId formId, Map<String, Object> answers, String notes) {
  }

  /// Input for `runs.cancel` — optional human-readable reason, stored as the run's `stopReason`.
  public record RunCancelInput(ObjectId id, @Nullable String reason) {
  }

  /// Input for `runs.resume` — optional reason, recorded as a human note the agent reads on its next turn.
  public record RunResumeInput(ObjectId id, @Size(max = 4096) @Nullable String reason) {
  }

  /// Compact [Run] view for list rows; `waitingSince` (set while a request is open) powers the queue's SLA clock.
  public record RunRow(
      ObjectId id,
      ObjectId projectId,
      ObjectId agentId,
      String name,
      String currentStepId,
      Run.Status status,
      @Nullable Instant waitingSince,
      @Nullable Instant createdAt) {
  }

  /// Output of `runs.list`.
  public record RunListResult(List<RunRow> items) {
  }

  /// Full [Run] view — its input, working and output areas, entered checklist state (keyed by step id;
  /// un-entered steps render from the live agent), the open (unanswered) requests, how it started, the run that
  /// started it (null for a top-level run or a deleted parent), and the runs it waits for.
  public record RunDetail(
      ObjectId id,
      ObjectId projectId,
      ObjectId agentId,
      String name,
      String currentStepId,
      Run.Status status,
      @Nullable String stopReason,
      RunData input,
      Working working,
      RunData output,
      Map<String, List<RunChecklistItem>> checklist,
      List<QueueRow> openRequests,
      Run.Origin origin,
      @Nullable RunRef parent,
      Run.@Nullable Join join) {
  }

  /// A run's id, agent and name, as a run detail names its parent.
  public record RunRef(ObjectId id, ObjectId agentId, String name) {
  }

  /// Input for `runs.submitData` — a human's patch of the run's working data, working files and/or
  /// checklist ticks ((stepId, index) into the run's entered checklists), recorded on the timeline as a
  /// human-sourced `action` event (`description` is its text).
  public record RunSubmitDataInput(
      ObjectId id,
      @Nullable MetadataPatch dataPatch,
      List<Attachment> addFiles,
      List<Event.ChecklistTick> checklistTicks,
      @Nullable String description) {
    /// True unless the input is a no-op — at least one of dataPatch, addFiles or checklistTicks must be set.
    @JsonIgnore
    @AssertTrue(message = "at least one of dataPatch, addFiles or checklistTicks is required")
    public boolean isAnyChangePresent() {
      return dataPatch != null || !addFiles.isEmpty() || !checklistTicks.isEmpty();
    }
  }

  /// Compact agent view, nested in its project's row; the FE joins queue/run rows to names by `id`.
  /// `schedule` is null when there is none.
  public record AgentRow(ObjectId id, ObjectId projectId, String name, @Nullable Schedule schedule) {
  }

  /// Full agent view: step graph (with checklist templates), metadata bag, context files, schedule
  /// (null = none), webhook (`webhookToken` null = off), `version`, the agent's context-staleness signal, and `summary`,
  /// what it does for the Playbook (`""` until first written).
  /// Webhook URL: `SystemDto.Info` domain + `/api/webhooks/trigger/<id>/<webhookToken>`.
  public record AgentDetail(ObjectId id, ObjectId projectId, String name, String instructions,
      Steps steps, Document metadata, List<Attachment> files,
      @Nullable Schedule schedule, @Nullable UUID webhookToken, WebhookView webhookAuth,
      int version, String summary) {
  }

  /// How the agent's webhook checks a call, as [WebhookAuth] without its secret.
  @RpcUnion
  public sealed interface WebhookView {
    record ApiKeyView() implements WebhookView {
    }

    record OpenView(@Nullable String eventIdHeader) implements WebhookView {
    }

    record HmacView(String header, WebhookAuth.Encoding encoding, String prefix, @Nullable String eventIdHeader)
        implements
          WebhookView {
    }

    record StandardWebhooksView() implements WebhookView {
    }
  }

  /// Input for `agents.setWebhookAuth` — the new mode; HMAC and Standard Webhooks carry their secret every time.
  public record AgentSetWebhookAuthInput(ObjectId id, @NotNull @Valid WebhookAuth auth) {
  }

  /// Input for `agents.setWebhookEnabled` — on makes a new URL, off drops it.
  public record AgentSetWebhookEnabledInput(ObjectId id, boolean on) {
  }

  /// Input for `agents.attachFiles` — uploads to claim as agent context files.
  public record AgentAttachFilesInput(ObjectId id, @NotEmpty List<Attachment> files) {
  }

  /// Input for `agents.detachFile` — the upload re-orphans and the sweep deletes it.
  public record AgentDetachFileInput(ObjectId id, ObjectId uploadId) {
  }

  /// Input for `agents.update` — the new display name; the assistant edits everything else.
  public record AgentUpdateInput(ObjectId id, @NotBlank String name) {
  }
}
