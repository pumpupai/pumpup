package pumpup.oss.config;

import module java.base;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import pumpup.common.auth.Role;

/// Top-level `users:` configuration loaded from `users.yaml` via `SPRING_CONFIG_ADDITIONAL_LOCATION`.
@Validated
@ConfigurationProperties
public record OssUsersProps(@NotEmpty List<@Valid UserEntry> users) {

  /// One configured OSS user from `users.yaml`.
  ///
  /// @param email Login email and external user identifier.
  /// @param password Bcrypt password hash (`$2a$` / `$2b$` / `$2y$`).
  /// @param role Organization role (`ADMIN` or `MEMBER`).
  /// @param name Optional display name (falls back to email via [#displayName()]).
  public record UserEntry(
      @NotBlank String email,
      @NotBlank String password,
      @NotNull Role role,
      @Nullable String name) {

    /// Lowercased login email used as the lookup key and external user id.
    public String normalizedEmail() {
      return email.trim().toLowerCase(Locale.ROOT);
    }

    /// Display name, falling back to [#normalizedEmail()] when omitted or blank.
    public String displayName() {
      return name != null && !name.isBlank() ? name.trim() : normalizedEmail();
    }
  }

  /// Ensures at least one `ADMIN` user is configured so the instance is never locked out.
  @AssertTrue(message = "users.yaml must define at least one ADMIN user")
  public boolean hasAdmin() {
    return users != null && users.stream().anyMatch(u -> u.role() == Role.ADMIN);
  }

  /// Ensures every configured email is unique (case-insensitive).
  @AssertTrue(message = "users.yaml contains duplicate user emails")
  public boolean hasUniqueEmails() {
    return users != null && users.stream().map(UserEntry::normalizedEmail).distinct().count() == users.size();
  }
}
