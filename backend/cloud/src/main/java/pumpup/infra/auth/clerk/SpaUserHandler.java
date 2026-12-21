package pumpup.infra.auth.clerk;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

import pumpup.controlplane.contract.ClerkJwtSupport;
import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;
import pumpup.core.billing.CloudEntitlementsCache;
import pumpup.domain.auth.AuthService;
import pumpup.infra.auth.PUJwtAuthenticationToken;
import pumpup.infra.auth.SpaUserPrincipal;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

/// Authenticates SPA session JWTs. The token supplies who, which org and the role/permissions; our ids, plan,
/// timezone and locale come from the DB through [AuthService]'s cached identity.
// NullAway off: Spring Security 7 makes Jwt claim accessors @Nullable; no safe default — let a missing claim NPE.
@SuppressWarnings("NullAway")
@Component
@RequiredArgsConstructor
public class SpaUserHandler implements Converter<Jwt, AbstractAuthenticationToken> {

  private static final ClerkJwtAuthoritiesConverter AUTHORITIES_CONVERTER = new ClerkJwtAuthoritiesConverter();

  // Token validation
  // add `aud` as static claim to token?
  final static List<String> REQUIRED_CLAIMS = List.of("o", ClerkJwtSupport.AZP_CLAIM, ClerkJwtSupport.STS_CLAIM,
      "email", "fn");

  private final AuthService authService;
  private final CloudEntitlementsCache entitlementsCache;
  private final PUConfigProps configProps;
  private final ControlPlaneProps controlPlaneProps;

  /// Signature-verified session JWT → authenticated token carrying [SpaUserPrincipal].
  @Override
  public AbstractAuthenticationToken convert(Jwt jwt) {
    ClerkJwtSupport.validateSessionClaims(jwt, configProps.appDomains(), REQUIRED_CLAIMS);
    var role = ClerkJwtSupport.requireRole(jwt);
    var authorities = AUTHORITIES_CONVERTER.resolve(jwt, role);
    var principal = mkPrincipal(jwt, role, authorities);
    return new PUJwtAuthenticationToken(jwt, principal);
  }

  /// Principal from the token's role and authorities plus our cached DB identity; a first sign-in creates the user.
  private SpaUserPrincipal mkPrincipal(Jwt jwt, Role role, Collection<GrantedAuthority> authorities) {
    // JWT includes email and fullName params, along with `o` object
    final var extId = jwt.getSubject();
    final var extTenantId = ClerkJwtSupport.requireOrgId(jwt);
    if (!extTenantId.equals(controlPlaneProps.clerkOrgId()))
      throw new InvalidBearerTokenException("Organization does not match this deployment");
    final var orgName = Objects.requireNonNullElse(jwt.getClaimAsString("o_name"), "My Organization");
    final var email = jwt.getClaimAsString("email");
    final var fullName = jwt.getClaimAsString("fn");

    var au = authService.findCreateAuthUser(extId, extTenantId, orgName, email, fullName);

    return new SpaUserPrincipal(
        au.userId(),
        au.tenantId(),
        extId,
        extTenantId,
        role,
        authorities,
        Plan.valueOf(entitlementsCache.get().plan()),
        au.timezone(),
        au.locale(),
        jwt);
  }
}
