package pumpup.infra.auth.clerk;

import module java.base;
import lombok.RequiredArgsConstructor;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.stereotype.Component;

import pumpup.common.auth.Plan;
import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyReq;
import pumpup.core.billing.CloudEntitlementsCache;
import pumpup.domain.auth.TenantStore;
import pumpup.infra.auth.ApiKeyPrincipal;
import pumpup.infra.auth.ApiKeyVerifier;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

/// Verifies opaque org-scoped Clerk API keys via the Control Plane (cached 30m) as an [OpaqueTokenIntrospector].
@Component
@RequiredArgsConstructor
public class ApiKeyHandler implements ApiKeyVerifier {

  private final ControlPlaneApi controlPlaneApi;
  private final CloudEntitlementsCache entitlementsCache;
  private final ControlPlaneProps controlPlaneProps;
  private final TenantStore tenantStore;

  /// Cache verified keys for 30m — a revoked key stays usable until its entry expires (acceptable for v1).
  private final Cache<String, Optional<ApiKeyPrincipal>> cache = Caffeine.newBuilder()
      .expireAfterWrite(Duration.ofMinutes(30))
      .maximumSize(10_000)
      .build();

  /// Resolve `token` to a cached principal, or fail the token as invalid.
  @Override
  public OAuth2AuthenticatedPrincipal introspect(String token) {
    return findPrincipal(token)
        .orElseThrow(() -> new BadOpaqueTokenException("Invalid, revoked, or expired API key"));
  }

  /// The cached principal of `token`; empty for an invalid, revoked or expired key.
  public Optional<ApiKeyPrincipal> findPrincipal(String token) {
    return cache.get(token, this::resolve);
  }

  /// Verify the secret with the Control Plane and resolve this pod's configured tenant; empty if invalid.
  private Optional<ApiKeyPrincipal> resolve(String secret) {
    var resp = controlPlaneApi.verifyApiKey(new VerifyApiKeyReq(secret));
    if (!resp.valid()) {
      return Optional.empty();
    }
    var clerkOrgId = controlPlaneProps.clerkOrgId();
    var plan = Plan.valueOf(entitlementsCache.get().plan());
    var keyName = Objects.requireNonNullElse(resp.name(), "");
    return tenantStore.find()
        .map(t -> ApiKeyPrincipal.of(t.id(), clerkOrgId, keyName, resp.scopes(), plan));
  }
}
