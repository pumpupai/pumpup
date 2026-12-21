package pumpup.domain.run;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Limit;

import pumpup.domain.common.PUDocument;
import pumpup.domain.common.PUMongoRepository;

/// Tenant scoping is automatic — [Event] is a [PUDocument], so `MongoTenantQueryAspect` adds the
/// `tenant` filter to every query; no explicit `tenantId` parameter needed.
public interface EventRepository extends PUMongoRepository<Event, ObjectId> {

  /// Per-run polling primitive — `_id > cursor` advances the agent's opaque cursor.
  /// Per-run ObjectId order is the wire sequence (no cross-run guarantee).
  List<Event> findByRunIdAndIdGreaterThanOrderByIdAsc(ObjectId runId, ObjectId cursor, Limit limit);

  /// Initial poll — same primitive without a cursor.
  List<Event> findByRunIdOrderByIdAsc(ObjectId runId, Limit limit);

  /// Analytics / manager view — every event for an agent, newest first by occurrence time.
  List<Event> findByAgentIdOrderByTimestampDesc(ObjectId agentId);

  /// One event by id, gated to the expected type — the decision path's request load.
  Optional<Event> findByIdAndEventType(ObjectId id, Event.EventType eventType);

  /// Has anything answered this request? Only response events carry `inResponseTo`, so plain
  /// existence is the pending check (v1 = at most one response per request).
  boolean existsByInResponseTo(ObjectId inResponseTo);

  /// Response events answering any of the given requests — the open-request answered-subtraction lookup.
  List<Event> findByInResponseToInAndEventTypeIn(Collection<ObjectId> requestIds,
      Collection<Event.EventType> types);

  /// One run's events of the given types — the per-run open-requests scan.
  List<Event> findByRunIdAndEventTypeIn(ObjectId runId, Collection<Event.EventType> types);

  /// Global relay cursor — `_id > cursor`, ascending, capped at `limit`. Cross-tenant (relay thread
  /// has no principal). Serves both the rewound first page and forward drain pages (strict `>`).
  List<Event> findByIdGreaterThanOrderByIdAsc(ObjectId cursor, Limit limit);

  /// Run-delete cascade — drops the runs' events (tenant-scoped via `PUMongoTemplate`).
  void deleteByRunIdIn(Collection<ObjectId> runIds);
}
