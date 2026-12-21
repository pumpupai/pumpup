package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;

import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event;
import pumpup.domain.run.RunTypes.Outcome;

/// `hitl.*` procedure DTOs — the human-decision write inputs and the request read surface, compiled into the FE's
/// generated RPC client by `jrpc-codegen`. Domain types ([Outcome], [MetadataPatch], [Event.Payload]) travel
/// on the wire directly.
public final class HitlDto {
  private HitlDto() {
  }

  /// Input for `hitl.decide` — the approval request to answer, the outcome, and an optional transition
  /// (applied atomically with the decision event). Decisions carry no metadata patch — the agent owns
  /// governed state; the human's input lives in the outcome.
  public record DecideApprovalInput(
      ObjectId requestId,
      Outcome outcome,
      @Nullable String transitionsTo) {
  }

  /// Input for `hitl.provide` — the elicitation request to answer, the per-field answers, and an
  /// optional transition. No metadata patch (the answers are the human's input).
  public record ProvideElicitationInput(
      ObjectId requestId,
      Map<String, Object> answers,
      @Nullable String transitionsTo) {
  }

  /// Input for `hitl.decline` — the elicitation request to close unanswered, with an optional note for the agent.
  public record DeclineElicitationInput(ObjectId requestId, @Nullable String note) {
  }

  /// One open (unanswered) [Event] request, flat for list rows; FE joins agent names via `projects.list`.
  /// Feeds `runs.get` → `RunDetail.openRequests`.
  public record QueueRow(
      ObjectId requestId,
      ObjectId runId,
      ObjectId projectId,
      ObjectId agentId,
      Event.EventType eventType,
      String summary,
      Instant requestedAt) {
  }

  /// Full [Event] request view feeding the decide/provide UI — the typed payload rides the wire as a
  /// discriminated union; `pending` is false once a response event exists.
  public record RequestDetail(
      ObjectId requestId,
      ObjectId runId,
      ObjectId agentId,
      Event.EventType eventType,
      Instant requestedAt,
      boolean pending,
      Event.Payload payload) {
  }
}
