package pumpup.infra.auth;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;

import pumpup.common.auth.Plan;

/// Principal for org API-key callers (the inbound trigger endpoint on `/api/**`) — no end-user. Also an
/// [OAuth2AuthenticatedPrincipal] so it drops straight into Spring's opaque-token resource server.
public record ApiKeyPrincipal(
    ObjectId tenantId,
    String extTenantId,
    String keyName,
    Plan plan,
    Collection<GrantedAuthority> baseAuthorities) implements PUPrincipal, OAuth2AuthenticatedPrincipal {

  /// Build from the verified key's org id, label, scopes (`ROLE_AGENT` plus a `SCOPE_*` per scope) and the
  /// tenant's plan.
  public static ApiKeyPrincipal of(ObjectId tenantId, String extTenantId, String keyName, List<String> scopes,
      Plan plan) {
    var auths = new ArrayList<GrantedAuthority>();
    auths.add(new SimpleGrantedAuthority("ROLE_AGENT"));
    scopes.forEach(s -> auths.add(new SimpleGrantedAuthority("SCOPE_" + s)));
    return new ApiKeyPrincipal(tenantId, extTenantId, keyName, plan, List.copyOf(auths));
  }

  /// Identifies the key in audit/logs, e.g. `agent:org_123:prod-key`.
  @Override
  public String getName() {
    return "agent:%s:%s".formatted(extTenantId, keyName);
  }

  /// No separate external id for an org key — reuses the audit-log name.
  @Override
  public String extUserId() {
    return getName();
  }

  /// No end user behind an org key — the shared system sentinel id.
  @Override
  public ObjectId userId() {
    return SystemPrincipal.SYSTEM_USER_ID;
  }

  /// Both interfaces declare this; Java needs the pick made explicit — [PUPrincipal]'s default is the one.
  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return PUPrincipal.super.getAuthorities();
  }

  /// Synthetic OAuth2 attributes — org id and key label, since an opaque token carries no JWT payload.
  @Override
  public Map<String, Object> getAttributes() {
    return Map.of("sub", extTenantId, "key_name", keyName);
  }

  /// No real user behind an org key — fixed UTC, since nothing in the key payload carries a timezone.
  @Override
  public ZoneId timezone() {
    return ZoneId.of("UTC");
  }

  /// No real user behind an org key — fixed US locale, for the same reason.
  @Override
  public Locale locale() {
    return Locale.US;
  }
}
