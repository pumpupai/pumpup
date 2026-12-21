package pumpup.domain.integration;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

/// Tenant scoping is automatic for principal-bound reads ([Secret] is a [pumpup.domain.common.PUDocument]).
public interface SecretRepository extends PUMongoRepository<Secret, ObjectId> {

  /// Name lookup — unique within a tenant.
  Optional<Secret> findByName(String name);
}
