package pumpup.infra.auth.sandbox;

import module java.base;

import org.bson.types.ObjectId;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;

import pumpup.common.auth.Plan;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.SystemPrincipal;

/// Principal of one `Bash` call's container on the sandbox RPC surface: the run it acts for, in its owner's tenant.
/// [SandboxGrants] holds it under the call's token while the container lives.
///
/// @param owner the principal the run's turn runs under
public record SandboxPrincipal(PUPrincipal owner, ObjectId projectId, ObjectId runId, ObjectId agentId)
    implements
      PUPrincipal,
      OAuth2AuthenticatedPrincipal {

  /// Identifies the call in audit and logs, e.g. `sandbox:6750…`.
  @Override
  public String getName() {
    return "sandbox:%s".formatted(runId);
  }

  @Override
  public String extUserId() {
    return getName();
  }

  /// No end user behind a sandbox call: the shared system sentinel id.
  @Override
  public ObjectId userId() {
    return SystemPrincipal.SYSTEM_USER_ID;
  }

  @Override
  public ObjectId tenantId() {
    return owner.tenantId();
  }

  @Override
  public String extTenantId() {
    return owner.extTenantId();
  }

  @Override
  public Plan plan() {
    return owner.plan();
  }

  @Override
  public Collection<GrantedAuthority> baseAuthorities() {
    return List.of(new SimpleGrantedAuthority("ROLE_SANDBOX"));
  }

  /// Both interfaces declare this; [PUPrincipal]'s default is the one.
  @Override
  public Collection<? extends GrantedAuthority> getAuthorities() {
    return PUPrincipal.super.getAuthorities();
  }

  /// Synthetic OAuth2 attributes: an opaque token carries no payload.
  @Override
  public Map<String, Object> getAttributes() {
    return Map.of("sub", getName());
  }

  @Override
  public ZoneId timezone() {
    return ZoneId.of("UTC");
  }

  @Override
  public Locale locale() {
    return Locale.US;
  }
}
