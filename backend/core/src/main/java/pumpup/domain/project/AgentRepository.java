package pumpup.domain.project;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.Query;

import pumpup.domain.common.PUMongoRepository;
import pumpup.domain.project.ProjectTypes.AgentSummary;
import pumpup.domain.run.HitlSearchService;

/// Dynamic filtering lives in [HitlSearchService].
public interface AgentRepository extends PUMongoRepository<Agent, ObjectId> {

  /// A project's agents.
  List<Agent> findByProjectId(ObjectId projectId);

  /// Every agent of the tenant, as its listing fields only.
  List<AgentSummary> findSummariesBy();

  /// A project's agents, as their listing fields only.
  List<AgentSummary> findSummariesByProjectId(ObjectId projectId);

  /// Agents whose enabled schedule has a slot at or before `now` — cross-tenant when the
  /// ticker calls with no principal.
  @Query("{'schedule.enabled': true, 'schedule.nextFireAt': {$lte: ?0}}")
  List<Agent> findDue(Instant now);
}
