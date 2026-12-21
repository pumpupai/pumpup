package pumpup.infra.auth;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import pumpup.common.auth.Plan;

/// Service-account principal for tenant-scoped system tasks (webhooks, scheduled jobs, internal flows)
/// where there's no end-user. userId is a sentinel all-zeros ObjectId — callers doing findById will
/// get empty Optional, which is the safe signal that this isn't a real user.
public record SystemPrincipal(
    ObjectId tenantId,
    String extTenantId,
    Plan plan) implements PUPrincipal {

  /// Sentinel value for userId() on a system principal; matches no real Mongo document.
  public static final ObjectId SYSTEM_USER_ID = new ObjectId("000000000000000000000000");

  /// Fixed sentinel name — there is no real username for a system principal.
  @Override
  public String getName() {
    return "system";
  }

  /// Fixed sentinel — there is no real external user id for a system principal.
  @Override
  public String extUserId() {
    return "system";
  }

  /// Sentinel id — see [#SYSTEM_USER_ID].
  @Override
  public ObjectId userId() {
    return SYSTEM_USER_ID;
  }

  /// Single fixed authority: system principals aren't scoped by org role.
  @Override
  public Collection<GrantedAuthority> baseAuthorities() {
    return List.of(new SimpleGrantedAuthority("ROLE_SYSTEM"));
  }

  /// Fixed UTC — a system principal has no real user timezone.
  @Override
  public ZoneId timezone() {
    return ZoneId.of("UTC");
  }

  /// Fixed US locale — a system principal has no real user locale.
  @Override
  public Locale locale() {
    return Locale.US;
  }
}
