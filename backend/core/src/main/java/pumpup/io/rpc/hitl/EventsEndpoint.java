package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.domain.auth.AuthService;
import pumpup.domain.run.Event;
import pumpup.domain.run.HitlSearchService;
import pumpup.io.rpc.dto.EventsDto.EventListInput;
import pumpup.io.rpc.dto.EventsDto.EventListResult;
import pumpup.io.rpc.dto.RpcDtoMapper;
import com.pumpup.jrpc.api.*;

/// `events.*` procedures — the general, filterable, paginated event read: the Event Viewer page
/// and (via the `runId` filter) the per-run timeline.
@Service
@RpcEndpoint(prefix = "events", surface = "spa")
@RequiredArgsConstructor
public class EventsEndpoint implements RpcBean {

  static final int DEFAULT_PAGE_SIZE = 50;

  private final HitlSearchService hitlSearchService;
  private final AuthService authService;
  private final RpcDtoMapper mapper;

  /// `events.list` — filterable, paginated event history for the Event Viewer page and per-run
  /// timelines (via `runId`). Query, member-gated when a project is named.
  @Query
  public EventListResult list(EventListInput in) {
    var pageNo = Objects.requireNonNullElse(in.page(), 0);
    var pageSize = Objects.requireNonNullElse(in.pageSize(), DEFAULT_PAGE_SIZE);
    // newest first (`_id` desc, fixed in v1), offset-paginated with an unpaginated total
    var page = hitlSearchService.searchEvents(in.projectId(), in.agentId(), in.runId(), in.types(),
        in.source(), in.from(), in.to(), pageNo, pageSize);
    var events = page.items();
    var ids = events.stream().map(Event::actorId).flatMap(Optional::stream).distinct().toList();
    // batch-resolve actor display names once per page rather than per row
    var names = authService.findDisplayNames(ids);
    var items = events.stream()
        .map(e -> mapper.toEventRow(e, e.actorId().map(names::get).orElse(null)))
        .toList();
    return new EventListResult(items, page.total());
  }
}
