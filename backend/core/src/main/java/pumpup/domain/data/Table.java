package pumpup.domain.data;

import module java.base;
import lombok.With;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.project.Project;
import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;

import static pumpup.common.Utils.toNonNull;

/// A named table of [TableRow]s on a project, which any agent of the project writes. Indexes: see the _0026 and _0031
/// migrations.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param projectId The [Project] the table is on; set at create, never changed.
/// @param name Unique in the project; the agent tools name the table by it.
/// @param description One line on what a row is; `""` when unset.
/// @param keyField The top-level field of a row's data whose text value is unique in the table.
/// @param fields Every top-level field name written to a row since the rows were last cleared, first seen first.
@With
@Document
public record Table(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull ObjectId projectId,
    @NotBlank String name,
    @NotNull String description,
    @NotBlank String keyField,
    @NotNull SequencedSet<String> fields) implements PUDocument {

  /// The BSON size cap of one row's data.
  public static final int ROW_MAX_BYTES = 8192;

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

  /// A new table on `projectId` with no fields seen yet. `id`/audit null → Spring fills on insert.
  public static Table create(ObjectId projectId, String name, String description,
      String keyField) {
    // id null until first save (entity pattern)
    return new Table(toNonNull(null), PUDocMeta.empty(), projectId, name, description, keyField,
        new LinkedHashSet<>());
  }
}
