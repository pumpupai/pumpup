package pumpup.domain.integration;

import lombok.With;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.EncryptionAlgorithms;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.ExplicitEncrypted;
import org.springframework.data.mongodb.core.mapping.Unwrapped;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;

import static pumpup.common.Utils.toNonNull;

/// An org-wide API key the hosted agent's sandbox scripts read as an environment variable. Write-only: no
/// surface returns `value`. Indexes: see _0003 migration.
///
/// @param id Mongo-assigned id; null at factory time.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param name The environment variable name, unique within a tenant.
/// @param value The key itself, under CSFLE, never queried.
/// @param updatedBy User who last set the value.
@With
@Document
public record Secret(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull @Pattern(regexp = "^[A-Z][A-Z0-9_]*$", message = "must be upper-case letters, digits and underscores, starting with a letter") String name,
    @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") @NotNull @Size(min = 8, max = 4096) String value,
    @NotNull ObjectId updatedBy) implements PUDocument {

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

  /// Fresh secret. `id`/audit null → Spring fills on insert.
  public static Secret create(String name, String value, ObjectId updatedBy) {
    // id null until first save (entity pattern)
    return new Secret(toNonNull(null), PUDocMeta.empty(), name, value, updatedBy);
  }
}
