package pumpup.domain.project;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

/// Tenant scoping is automatic for principal-bound reads ([Project] is a [pumpup.domain.common.PUDocument]).
public interface ProjectRepository extends PUMongoRepository<Project, ObjectId> {

  /// The projects bound to the connection.
  List<Project> findByMcpConnections(ObjectId connectionId);

  /// The projects whose `members` hold `userId`.
  List<Project> findByMembers(ObjectId userId);
}
