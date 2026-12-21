package pumpup.domain.data;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUMongoRepository;

/// Row writes and finds are targeted [org.springframework.data.mongodb.core.MongoTemplate] calls in [TableService].
public interface TableRowRepository extends PUMongoRepository<TableRow, ObjectId> {

  long countByTableId(ObjectId tableId);

  /// Delete the table's rows.
  void deleteByTableId(ObjectId tableId);

  /// Delete the rows of every table of the project.
  void deleteByProjectId(ObjectId projectId);
}
