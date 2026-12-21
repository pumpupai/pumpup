package pumpup.domain.run;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.repository.Query;

import pumpup.domain.common.PUMongoRepository;

/// Dynamic filtering lives in [HitlSearchService].
public interface RunRepository extends PUMongoRepository<Run, ObjectId> {

  /// Every run under an agent, any status — the delete-cascade read (`AgentService.deleteAgent`).
  List<Run> findByAgentId(ObjectId agentId);

  /// An agent's runs filtered to the given statuses — backs [#findLiveByAgentId].
  List<Run> findByAgentIdAndStatusIn(ObjectId agentId, Collection<Run.Status> statuses);

  /// Runs still moving — the ones a steps edit can strand. Finished runs (DONE/CANCELLED/ERROR) are safe.
  default List<Run> findLiveByAgentId(ObjectId agentId) {
    return findByAgentIdAndStatusIn(agentId, EnumSet.of(Run.Status.RUNNING, Run.Status.WAITING));
  }

  /// Tenant-auto-scoped; the agent match guards against a run from another agent.
  Optional<Run> findByIdAndAgentId(ObjectId id, ObjectId agentId);

  /// By status across agents — cross-tenant when called with no principal (the boot rescan).
  List<Run> findByStatusIn(Collection<Run.Status> statuses);

  /// A project's runs that the system stopped for an unauthorized MCP connection — the reconnect's resume read.
  List<Run> findByProjectIdAndAutoResumeTrue(ObjectId projectId);

  /// The run a webhook delivery with this `Idempotency-Key` already created, for the replay reply.
  @Query("{'agentId': ?0, 'origin.idempotencyKey': ?1}")
  Optional<Run> findByAgentIdAndOriginIdempotencyKey(ObjectId agentId, String idempotencyKey);

  /// Runs created at or after `since` — cross-tenant when called with no principal (OSS telemetry).
  @Query(value = "{'_audit.createdAt': {$gte: ?0}}", count = true)
  long countCreatedSince(Instant since);
}
