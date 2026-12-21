package pumpup.infra.auth;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import pumpup.common.auth.Feature;
import pumpup.common.auth.Plan;

/// Common principal interface used throughout. Implementors:
/// - SPA users — `SpaUserPrincipal`, from the auth provider's session JWT
/// - Agents — `ApiKeyPrincipal`, from the opaque org API key
/// - Per-tenant system work — `SystemPrincipal` (`AuthUtils.getOrgSystemToken`)
///
/// NOTE — previously exposed `UserAuth user()` as a per-request user snapshot; dropped in favour
/// of `CurrentUserService.getUser()` (cheap Mongo `_id` lookup). timezone/locale stay for hot paths.
public interface PUPrincipal extends Principal, AuthenticatedPrincipal {

  /// Alias for [#getName()], for call sites that read better as "username".
  default String getUsername() {
    return getName();
  }

  // ext Ids
  /// The user's external auth-provider id, or a sentinel for a non-user principal (see [SystemPrincipal]).
  String extUserId();

  String extTenantId();

  // DB ids
  /// The user's Mongo `_id`, or a sentinel for a non-user principal (see [SystemPrincipal]).
  ObjectId userId();

  ObjectId tenantId();

  /// The tenant's billing tier — from the tenant loaded in the DB, on every auth path.
  Plan plan();

  /// Features the tier entitles.
  default Set<Feature> features() {
    return plan().features();
  }

  /// Whether the tier entitles `feature`.
  default boolean hasFeature(Feature feature) {
    return features().contains(feature);
  }

  /// Authorities specific to the principal kind — `ROLE_*`, `SCOPE_*`, `org:*` permissions.
  Collection<GrantedAuthority> baseAuthorities();

  /// All granted authorities: [#baseAuthorities] plus `plan:‹slug›` / `feature:‹slug›` for the tier.
  default Collection<? extends GrantedAuthority> getAuthorities() {
    var auths = new ArrayList<>(baseAuthorities());
    auths.add(new SimpleGrantedAuthority(plan().authority()));
    features().forEach(f -> auths.add(new SimpleGrantedAuthority(f.authority())));
    return auths;
  }

  /// Whether the principal is an org admin; false for a principal that is not a user.
  default boolean isAdmin() {
    return false;
  }

  ZoneId timezone();

  Locale locale();

  //  default Locale getLocaleX() {
  //    return Locale.forLanguageTag(locale());
  //  }
  //
  //  default ZoneId getZoneId() {
  //    return ZoneId.of(timezone());
  //  }

}
