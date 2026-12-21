package pumpup.domain.data;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

public interface TableRepository extends PUMongoRepository<Table, ObjectId> {

  /// A project's tables, oldest first.
  List<Table> findByProjectIdOrderByIdAsc(ObjectId projectId);

  /// The project's table with this name.
  Optional<Table> findByProjectIdAndName(ObjectId projectId, String name);

  /// Delete the project's tables.
  void deleteByProjectId(ObjectId projectId);
}
