package pumpup.domain.auth;

import module java.base;
import lombok.With;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonIgnore;
import pumpup.domain.common.HasId;
import org.bson.types.ObjectId;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import static pumpup.common.Utils.toNonNull;

/// User entity — a user within a tenant. Identity is sourced from the external auth provider via
/// `extId`; local password and OAuth state are no longer modelled here. Indexes: see _0001 migration.
///
/// @param extId Auth provider's `sub` claim — primary external identifier.
@With
@Document
public record User(
    @Id ObjectId id,

    @NotNull String extId,

    @NotNull String email,

    @NotNull @Size(min = 1, max = 128) String fullName,

    @NotNull ZoneId timezone,

    @NotNull Locale locale,

    @NotNull Boolean isActive,

    @NotNull Boolean hasOnboarded,

    @Valid @NotNull UserSettings userSettings,

    @CreatedDate @NotNull Instant createdAt)
    implements
      HasId<ObjectId> {

  /// Smart factory — required fields only; defaults filled in. Id and `createdAt` are populated
  /// by Spring Data on first save (null `@Id` → `isNew=true` triggers @CreatedDate).
  public static User create(String extId, String email, String fullName) {
    // id/createdAt null until first save (entity pattern)
    return new User(
        toNonNull(null), extId, email, fullName,
        ZoneId.of("America/Los_Angeles"), Locale.US,
        true, false,
        UserSettings.empty(),
        toNonNull(null));
  }

  /// Given name — the first whitespace-separated token of `fullName`.
  public String shortName() {
    return fullName.split(" ")[0];
  }

  /// Alias of `timezone` for callers expecting a `zoneId()` accessor; excluded from the wire via `@JsonIgnore`.
  @JsonIgnore
  public ZoneId zoneId() {
    return timezone;
  }

  /// Per-user preferences — empty until real settings are designed.
  public record UserSettings() {
    /// Settings for a newly created user.
    public static UserSettings empty() {
      return new UserSettings();
    }
  }
}
