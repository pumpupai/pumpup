package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PositiveOrZero;

import org.bson.types.ObjectId;

import pumpup.domain.common.Types;
import pumpup.domain.run.Event;

/// `events.*` procedure DTOs — the general filterable event read, compiled into the FE's generated RPC client by
/// `jrpc-codegen`. Domain types ([Event.Payload], [Types.Actor]) travel on the wire directly.
public final class EventsDto {
  private EventsDto() {
  }

  /// Input for `events.list` — every filter optional (empty `types` = no type filter; `from`/`to`
  /// half-open `[from, to)` over `timestamp`); null `page` → 0 (0-based), null `pageSize` → the
  /// default. Nullable boxed ints, not primitives — the wire fails null-into-primitive binds.
  public record EventListInput(
      @Nullable ObjectId projectId,
      @Nullable ObjectId agentId,
      @Nullable ObjectId runId,
      List<Event.EventType> types,
      Types.@Nullable Actor source,
      @Nullable Instant from,
      @Nullable Instant to,
      @Nullable @PositiveOrZero Integer page,
      @Nullable @Min(1) @Max(200) Integer pageSize) {
  }

  /// One event row — mirrors [Event]'s public fields (minus tenant/audit meta); governed data rides the
  /// typed `payload`; `actorName` resolves the acting user (decider/answerer/assignee), else null.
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
      Event.Payload payload,
      @Nullable String actorName) {
  }

  /// Output of `events.list` — one page plus the unpaginated total for the pager.
  public record EventListResult(List<EventRow> items, long total) {
  }
}
