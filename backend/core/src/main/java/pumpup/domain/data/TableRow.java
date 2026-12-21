package pumpup.domain.data;

import module java.base;
import lombok.With;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;

import static pumpup.common.Utils.toNonNull;

/// One row of a [Table]. Indexes: see the _0026 migration.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param projectId The project of the table.
/// @param tableId The [Table] the row is in.
/// @param key A copy of `data[keyField]`, unique in the table.
/// @param data The row's fields, as the agent wrote them.
@With
@Document
public record TableRow(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull ObjectId projectId,
    @NotNull ObjectId tableId,
    @NotBlank String key,
    @NotNull org.bson.Document data) implements PUDocument {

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

  /// A new row of `table`. `id`/audit null → Spring fills on insert.
  public static TableRow create(Table table, String key, org.bson.Document data) {
    // id null until first save (entity pattern)
    return new TableRow(toNonNull(null), PUDocMeta.empty(), table.projectId(), table.id(), key,
        data);
  }
}
