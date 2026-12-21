package pumpup.infra.auth;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;

/// In-memory, immutable principal for the current request's user, built from the User DB entity
/// and JWT claims.
// NullAway off: Spring Security 7 makes Jwt claim accessors @Nullable; no safe default — let a missing claim NPE.
@SuppressWarnings("NullAway")
public record SpaUserPrincipal(
    ObjectId userId,
    ObjectId tenantId,
    String extUserId,
    String extTenantId,
    Role role,
    Collection<GrantedAuthority> baseAuthorities,
    Plan plan,
    ZoneId timezone,
    Locale locale,
    Jwt jwt) implements PUPrincipal {

  @Override
  public boolean isAdmin() {
    return role.isAdmin();
  }

  /// Identifies the user in audit/logs by their external user id.
  @Override
  public String getName() {
    return extUserId; // which id to use
  }

  /// The user's primary email address from the JWT.
  public String email() {
    return jwt.getClaimAsString("email");
  }

  /// The user's name from the JWT (`fn`, or standard OIDC `name` / `preferred_username`, falling back to email).
  public String fullName() {
    return Stream.of("fn", "name", "preferred_username")
        .map(jwt::getClaimAsString)
        .filter(s -> s != null && !s.isBlank())
        .findFirst()
        .orElseGet(this::email);
  }

  /// The organization's display name from the JWT's `o` org claim.
  public String orgName() {
    var org = jwt.getClaimAsMap("o");
    return org == null ? "" : (String) org.getOrDefault("name", "");
  }
}
