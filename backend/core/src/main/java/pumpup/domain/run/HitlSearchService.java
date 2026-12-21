package pumpup.domain.run;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;

import pumpup.domain.common.Types;
import pumpup.infra.auth.ProjectAccess;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static pumpup.common.Utils.mkPath;

/// Dynamic list/search queries over the HITL aggregates — optional filters compose into one [Query]
/// (null = skip), so adding a filter is one `if`, not a new repo method per combination. Tenant
/// scoping is automatic (the tenant aspect intercepts every template call carrying a [Query]).
/// Sort/limit/pagination extend here via `query.with(...)` when needed.
/// Property paths are method references (`where(Event::runId)`) — renames track at compile time.
@Service
@RequiredArgsConstructor
public class HitlSearchService {

  private final MongoTemplate mongoTemplate;
  private final ProjectAccess projectAccess;

  /// Runs filtered by any combination of project, agent, status, case-insensitive name substring and direct parent
  /// run.
  /// A named project must be one the caller is a member of; with none, the caller gets the runs of their projects.
  public List<Run> searchRuns(@Nullable ObjectId projectId, @Nullable ObjectId agentId, Run.@Nullable Status status,
      @Nullable String name, @Nullable ObjectId parentRunId) {
    var query = new Query();
    // one criteria on projectId: a named project is checked, no project is narrowed to the caller's projects
    if (projectId != null) {
      projectAccess.requireMember(projectId);
      query.addCriteria(where(Run::projectId).is(projectId));
    } else
      query.addCriteria(where(Run::projectId).in(projectAccess.findMemberProjectIds()));
    if (agentId != null)
      query.addCriteria(where(Run::agentId).is(agentId));
    if (status != null)
      query.addCriteria(where(Run::status).is(status));
    if (name != null && !name.isBlank())
      query.addCriteria(where(Run::name).regex(Pattern.quote(name.trim()), "i"));
    if (parentRunId != null)
      query.addCriteria(mkParentCriteria(parentRunId));
    return mongoTemplate.find(query, Run.class);
  }

  /// How many runs the run started itself; its grandchildren are not counted.
  public long countChildRuns(ObjectId runId) {
    var query = new Query(mkParentCriteria(runId));
    return mongoTemplate.count(query, Run.class);
  }

  /// Runs whose nearest parent is `runId`; a string path, as a method-reference path cannot name a list position.
  private static Criteria mkParentCriteria(ObjectId runId) {
    return where("origin.parents.0.runId").is(runId);
  }

  /// One page of events matching the optional filters (null/empty = skip), newest first by `_id`;
  /// `total` counts the full unpaginated match. The project rule of [#searchRuns] applies.
  public EventPage searchEvents(@Nullable ObjectId projectId, @Nullable ObjectId agentId, @Nullable ObjectId runId,
      @Nullable Collection<Event.EventType> types, Types.@Nullable Actor source,
      @Nullable Instant from, @Nullable Instant to, int page, int pageSize) {
    if (projectId != null)
      projectAccess.requireMember(projectId);
    // built twice: the tenant aspect mutates each Query in place, and count would otherwise honor skip/limit
    var countQuery = mkEventQuery(projectId, agentId, runId, types, source, from, to);
    var total = mongoTemplate.count(countQuery, Event.class);
    var pageQuery = mkEventQuery(projectId, agentId, runId, types, source, from, to)
        .with(Sort.by(Sort.Direction.DESC, mkPath(Event::id)))
        .skip((long) page * pageSize)
        .limit(pageSize);
    var items = mongoTemplate.find(pageQuery, Event.class);
    return new EventPage(items, total);
  }

  /// Optional filters composed into a fresh [Query]; `from`/`to` are half-open `[from, to)` over
  /// `timestamp` and share one criteria object (a second criteria on `Event::timestamp` would throw).
  private Query mkEventQuery(@Nullable ObjectId projectId, @Nullable ObjectId agentId,
      @Nullable ObjectId runId, @Nullable Collection<Event.EventType> types, Types.@Nullable Actor source,
      @Nullable Instant from, @Nullable Instant to) {
    var query = new Query();
    if (projectId != null)
      query.addCriteria(where(Event::projectId).is(projectId));
    else
      query.addCriteria(where(Event::projectId).in(projectAccess.findMemberProjectIds()));
    if (agentId != null)
      query.addCriteria(where(Event::agentId).is(agentId));
    if (runId != null)
      query.addCriteria(where(Event::runId).is(runId));
    if (types != null && !types.isEmpty())
      query.addCriteria(where(Event::eventType).in(types));
    if (source != null)
      query.addCriteria(where(Event::source).is(source));
    if (from != null || to != null) {
      var range = where(Event::timestamp);
      if (from != null)
        range = range.gte(from);
      if (to != null)
        range = range.lt(to);
      query.addCriteria(range);
    }
    return query;
  }

  /// One page of events + the unpaginated total for the pager.
  public record EventPage(List<Event> items, long total) {
  }
}
