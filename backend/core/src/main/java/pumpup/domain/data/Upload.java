package pumpup.domain.data;

import module java.base;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.run.Run;

import static pumpup.common.Utils.toNonNull;

/// A hosted file in the object store. Referenced by `_id` from a [Run]'s
/// `attachments`; the content fields are an immutable snapshot of the stored object.
/// `expiresAt` is the orphan-sweep "keep" signal: set on upload, unset once attached.
/// Indexes: see _0001 migration.
///
/// @param id Mongo-assigned id; null at factory time. Runs reference the upload by this id.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param contentType Declared (allowlisted) content-type, stored as-is.
/// @param size Byte size read back from the store after write.
/// @param checksum Store-reported crc32c (base64) — the integrity snapshot.
/// @param objectKey Object key `{tenant}/{yyyy}/{mm}/{dd}/{uuid}` — the only place it lives; never recomputed.
/// @param extraction The extracted-text sibling, when one was written; null when skipped or failed.
/// @param extractionError Why extraction failed; null otherwise. Both null = model-readable text, skipped.
/// @param pageCount A PDF's page count, read at extraction; null for any other type, or when extraction failed.
/// @param createdBy The principal that uploaded (resolved by the controller; agnostic to caller type).
/// @param expiresAt Orphan-sweep deadline; null once attached (the "keep" signal).
/// @param owner What claimed this upload; null until claimed.
@With
@Document
public record Upload(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull @NotBlank String contentType,
    long size,
    @NotNull @NotBlank String checksum,
    @NotNull @NotBlank String objectKey,
    @Nullable Extraction extraction,
    @Nullable String extractionError,
    @Nullable Integer pageCount,
    @NotNull @NotBlank String createdBy,
    @Nullable Instant expiresAt,
    @Nullable Owner owner) implements PUDocument {

  @Override
  public boolean equals(Object o) {
    return idEquals(o);
  }

  @Override
  public int hashCode() {
    return idHashCode();
  }

  @Override
  public String toString() {
    return idToString();
  }

  /// Fresh upload — unattached, expiring at `expiresAt`. `id`/audit null → Spring fills on insert.
  public static Upload create(String createdBy, String contentType, long size,
      String checksum, String objectKey, Instant expiresAt) {
    // id null until first save (entity pattern)
    return new Upload(toNonNull(null), PUDocMeta.empty(), contentType, size, checksum,
        objectKey, null, null, null, createdBy, expiresAt, null);
  }

  /// A new unclaimed upload with this one's content at `objectKey`.
  ///
  /// @param extraction The copy of this upload's extracted text, if it has one.
  public Upload copyAt(String objectKey, @Nullable Extraction extraction, Instant expiresAt) {
    var copy = create(createdBy, contentType, size, checksum, objectKey, expiresAt);
    return copy.withExtraction(extraction).withExtractionError(extractionError).withPageCount(pageCount);
  }

  /// The extracted-text sibling — both fields exist together or not at all.
  ///
  /// @param path Sibling object key (`{objectKey}.txt`) holding the extracted text.
  /// @param checksum The sibling's crc32c (base64) — lets the workspace mirror sync like the source dirs.
  public record Extraction(String path, String checksum) {
  }

  /// What an upload is claimed for, each arm with its back-refs.
  public sealed interface Owner {
    /// The run event that contributed the file.
    record Run(ObjectId runId, ObjectId eventId) implements Owner {
    }

    /// An agent's context files.
    record Agent(ObjectId id) implements Owner {
    }

    /// A project's context files.
    record Project(ObjectId id) implements Owner {
    }

    /// An assistant message's attachments, until compaction drops the message from the replay.
    record Assistant(ObjectId id) implements Owner {
    }
  }
}
