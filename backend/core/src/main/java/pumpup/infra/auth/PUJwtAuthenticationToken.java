package pumpup.infra.auth;

import module java.base;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/// [JwtAuthenticationToken] whose principal is our resolved [PUPrincipal] rather than the raw Jwt —
/// the token wrapper of the SPA jwt converter.
public class PUJwtAuthenticationToken extends JwtAuthenticationToken {

  private final PUPrincipal principal;

  /// Authenticated token: authorities and name come from the already-resolved principal.
  public PUJwtAuthenticationToken(Jwt jwt, PUPrincipal principal) {
    super(jwt, principal.getAuthorities(), principal.getName());
    this.principal = principal;
  }

  /// The resolved [PUPrincipal], not the raw `Jwt` that `JwtAuthenticationToken` would return.
  @Override
  public Principal getPrincipal() {
    return principal;
  }
}
