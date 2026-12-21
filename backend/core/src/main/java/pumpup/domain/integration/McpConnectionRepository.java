package pumpup.domain.integration;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

/// Tenant scoping is automatic for principal-bound reads ([McpConnection] is a [PUDocument]). The OAuth
/// callback path runs with no principal, so its reads are unscoped; the single-use `state` gates that path, the id
/// is not a secret.
public interface McpConnectionRepository extends PUMongoRepository<McpConnection, ObjectId> {

  /// Labels sharing a base slug — the collision-suffix pick at connect time.
  List<McpConnection> findByLabelStartingWith(String prefix);
}
