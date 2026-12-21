package pumpup.io.rpc.dto;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;

/// DTOs for the `secrets.*` procedures — the settings list and its edits. No output carries a value.
public final class SecretDto {
  private SecretDto() {
  }

  /// One secret for the settings list; `updatedByName` is the resolved display name.
  public record SecretRow(ObjectId id, String name, ObjectId updatedBy, @Nullable String updatedByName,
      Instant updatedAt) {
  }

  /// Output of `secrets.list`.
  public record SecretListResult(List<SecretRow> items) {
  }

  /// Input for `secrets.create`; the name and value rules are on [pumpup.domain.integration.Secret].
  public record SecretCreateInput(@NotBlank String name, @NotBlank String value) {
  }

  /// Input for `secrets.rotate`: the secret and its new value.
  public record SecretRotateInput(@NotNull ObjectId id, @NotBlank String value) {
  }
}
