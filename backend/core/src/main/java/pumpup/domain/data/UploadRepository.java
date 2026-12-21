package pumpup.domain.data;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.domain.common.PUDocument;
import pumpup.domain.common.PUMongoRepository;

/// Tenant scoping is automatic for principal-bound reads ([Upload] is a [PUDocument]); the orphan
/// sweep runs with no principal, so its scan is intentionally cross-tenant.
public interface UploadRepository extends PUMongoRepository<Upload, ObjectId> {

  /// Orphan-sweep candidates — uploads whose keep-window lapsed (`expiresAt < cutoff`); attached
  /// uploads have `expiresAt` unset and never match.
  List<Upload> findByExpiresAtBefore(Instant cutoff);

  /// Batch-load for the consume resolver — the uploads behind a run's `attachment://` URIs.
  List<Upload> findByIdIn(Collection<ObjectId> ids);
}
