package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import pumpup.domain.run.Event;
import pumpup.domain.run.Event.EventType;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.Run;

import static pumpup.common.Utils.notFound;

/// Read side of the HITL surface: the open (unanswered) requests on a run, composing the run detail
/// view. Returns domain events — the io layer maps to CommonDto.
@Service
@RequiredArgsConstructor
public class HitlQueryService {

  private static final Set<EventType> RESPONSE_TYPES = Set.of(EventType.APPROVAL_DECIDED,
      EventType.ELICITATION_PROVIDED, EventType.ELICITATION_DECLINED);

  private final EventRepository eventRepository;

  /// Open (unanswered) requests on one run — composes the run detail view.
  public List<Event> findOpenRequests(Run run) {
    // a halt makes requests dormant; a resume brings the gate back, so nothing is offered on a finished run
    if (run.finished())
      return List.of();
    var requests = eventRepository.findByRunIdAndEventTypeIn(run.id(), EventType.REQUEST_TYPES);
    return subtractAnswered(requests);
  }

  /// Drop every request that already has a response event pointing back at it.
  private List<Event> subtractAnswered(List<Event> requests) {
    if (requests.isEmpty())
      return requests;
    var requestIds = requests.stream().map(Event::id).toList();
    var answered = eventRepository.findByInResponseToInAndEventTypeIn(requestIds, RESPONSE_TYPES).stream()
        .map(Event::inResponseTo)
        .collect(Collectors.toSet());
    return requests.stream().filter(e -> !answered.contains(e.id())).toList();
  }

  /// One request event by id — 404 for a missing id or one that resolves to a non-request event type.
  public Event loadRequest(ObjectId id) {
    return eventRepository.findById(id)
        .filter(e -> EventType.REQUEST_TYPES.contains(e.eventType()))
        .orElseThrow(notFound("Unknown request: %s".formatted(id)));
  }

  /// Pending until some event records a response to the request.
  public boolean isPending(Event request) {
    return !eventRepository.existsByInResponseTo(request.id());
  }

  /// One run's event tail, ascending `_id`; null cursor reads from the start, else `_id > cursor`.
  public List<Event> findRunEvents(ObjectId runId, @Nullable ObjectId cursor, int limit) {
    return switch (cursor) {
      case ObjectId c -> eventRepository.findByRunIdAndIdGreaterThanOrderByIdAsc(runId, c, Limit.of(limit));
      case null -> eventRepository.findByRunIdOrderByIdAsc(runId, Limit.of(limit));
    };
  }
}
