package pumpup.domain.common;

import module java.base;
import lombok.With;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.mongodb.core.mapping.Field;

/// Shared metadata every Mongo entity embeds via `@Unwrapped`, keeping `_audit` flat alongside the
/// entity's own `_id` — Spring Data won't populate a generated id into an `@Unwrapped` component,
/// so `@Id` stays on the entity directly.
@With
public record PUDocMeta(
    @JsonProperty(value = "_audit", access = JsonProperty.Access.READ_ONLY) @Field("_audit") @NotNull //@Valid
    Types.Audit audit) {

  /// Fresh metadata for a new entity. Audit is initialised via [Types.Audit#empty];
  /// Spring auditing fills the four components on first save.
  public static PUDocMeta empty() {
    return new PUDocMeta(Types.Audit.empty());
  }
}
