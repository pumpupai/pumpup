package pumpup.infra.auth;

import module java.base;

import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

/// Verifies opaque org-scoped API keys for `/api/**` and webhook triggers.
public interface ApiKeyVerifier extends OpaqueTokenIntrospector {

  /// Resolve `token` to a verified principal; empty if invalid, revoked, or expired.
  Optional<ApiKeyPrincipal> findPrincipal(String token);
}
