package pumpup.domain.data;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

public interface FormRepository extends PUMongoRepository<Form, ObjectId> {

  /// A project's forms, oldest first.
  List<Form> findByProjectIdOrderByIdAsc(ObjectId projectId);

  /// The form with this public link token; called with no principal, so it reads across tenants.
  Optional<Form> findByPublicToken(UUID publicToken);

  /// Delete the forms that start runs of the agent.
  void deleteByAgentId(ObjectId agentId);
}
