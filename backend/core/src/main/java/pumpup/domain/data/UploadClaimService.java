package pumpup.domain.data;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.data.Upload.Owner;
import pumpup.infra.config.properties.UploadProps;

/// The upload claim lifecycle, shared by the run, agent and project aggregates: a claim stamps the owner
/// and clears the orphan deadline (the "keep" signal); release is the single inverse — the
/// deadline restarts and the hourly sweep deletes. Callers run this inside their own transaction.
@Service
@RequiredArgsConstructor
public class UploadClaimService {

  private final UploadRepository uploadRepository;
  private final UploadProps uploadProps;
  private final Clock clock;

  /// Claim `uploadId` for `owner`.
  public void claim(ObjectId uploadId, Owner owner) {
    var claimed = loadClaimable(uploadId).withExpiresAt(null).withOwner(owner);
    uploadRepository.save(claimed);
  }

  /// Tenant-scoped load; unknown / already-claimed collapse to one rejection (no leak).
  private Upload loadClaimable(ObjectId uploadId) {
    return uploadRepository.findById(uploadId)
        .filter(u -> u.owner() == null)
        .orElseThrow(() -> new ValidationException("Unknown or unusable attachment: " + uploadId));
  }

  /// Release a claim — the owner clears and the orphan deadline restarts, so the sweep deletes the blob
  /// unless it's re-claimed first.
  public void release(ObjectId uploadId) {
    var released = uploadRepository.findByIdThrow(uploadId)
        .withOwner(null)
        .withExpiresAt(clock.instant().plus(uploadProps.orphanTtl()));
    uploadRepository.save(released);
  }
}
