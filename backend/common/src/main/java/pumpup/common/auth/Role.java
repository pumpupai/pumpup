package pumpup.common.auth;

import module java.base;

import org.jspecify.annotations.Nullable;

/// User's role within their org.
public enum Role {
  ADMIN,
  MEMBER;

  public boolean isAdmin() {
    return this == ADMIN;
  }

  /// Spring Security authority form (`ROLE_` prefix → matched by `hasRole(...)`).
  public String authority() {
    return "ROLE_" + name();
  }

  /// Maps a role name (e.g. `admin`, `member`, any case) to a Role; empty if unknown or absent.
  public static Optional<Role> fromName(@Nullable String rol) {
    return Arrays.stream(values())
        .filter(r -> r.name().equalsIgnoreCase(rol))
        .findFirst();
  }
}
