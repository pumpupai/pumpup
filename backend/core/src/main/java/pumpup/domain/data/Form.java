package pumpup.domain.data;

import module java.base;
import lombok.With;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.project.Project;
import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.run.RunTypes.Field;

import static pumpup.common.Utils.toNonNull;

/// A typed form on a project; a member's answers become the input of a new run of one of the project's agents.
/// Indexes: see the _0017 and _0031 migrations.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param projectId The [Project] the form is on; set at create, never changed.
/// @param agentId The agent of that project a submission starts a run of.
/// @param name Display name.
/// @param description Shown above the form; `""` when unset.
/// @param fields The questions; answers are keyed by field id, unique in the form.
/// @param publicToken The random UUIDv4 in the form's public link `/f/<token>`; null while the form has no link.
@With
@Document
public record Form(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull ObjectId projectId,
    @NotNull ObjectId agentId,
    @NotBlank String name,
    @NotNull String description,
    @NotNull List<@Valid Field> fields,
    @Nullable UUID publicToken) implements PUDocument {

  public Form {
    var ids = fields.stream().map(Field::id).collect(Collectors.toSet());
    if (ids.size() != fields.size())
      throw new IllegalArgumentException("form %s has duplicate field ids".formatted(name));
  }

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

  public boolean hasPublicLink() {
    return publicToken != null;
  }

  /// A new private form on `projectId` for `agentId`. `id`/audit null → Spring fills on insert.
  public static Form create(ObjectId projectId, ObjectId agentId, String name, String description,
      List<Field> fields) {
    // id null until first save (entity pattern)
    return new Form(toNonNull(null), PUDocMeta.empty(), projectId, agentId, name, description, fields,
        null);
  }
}
