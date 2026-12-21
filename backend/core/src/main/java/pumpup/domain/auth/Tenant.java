package pumpup.domain.auth;

import module java.base;
import lombok.With;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import pumpup.domain.common.HasId;
import pumpup.domain.integration.SkillTypes.SkillSettings;

import static pumpup.common.Utils.toNonNull;

/// Tenant entity — a business/organization in the system. Identity is sourced from the external auth provider
/// via `extId`. Not a [pumpup.domain.common.PUDocument] — Tenant *is* the tenant.
/// Indexes: see _0001 migration.
///
/// @param extId External org id (the auth provider's org id, `"default"` in OSS).
@With
@Document
public record Tenant(
    @Id ObjectId id,

    @NotNull String extId,

    @NotNull @Size(min = 1, max = 128) String name,

    @CreatedDate @NotNull Instant createdAt,

    @NotNull @Valid TenantProps tenantProps)
    implements
      HasId<ObjectId> {

  /// Smart factory — required fields only; defaults filled in. Id and `createdAt` are populated
  /// by Spring Data on first save (null `@Id` → `isNew=true` triggers @CreatedDate).
  public static Tenant create(String extId, String name) {
    // id/createdAt null until first save (entity pattern)
    return new Tenant(toNonNull(null), extId, name, toNonNull(null), TenantProps.empty());
  }

  /// Per-tenant configuration.
  @With
  public record TenantProps(SkillSettings skills) {
    /// Props for a newly created tenant.
    public static TenantProps empty() {
      return new TenantProps(SkillSettings.empty());
    }
  }
}
