package pumpup.oss.auth;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

import pumpup.common.auth.Plan;
import pumpup.domain.auth.AuthService;
import pumpup.infra.auth.PUJwtAuthenticationToken;
import pumpup.infra.auth.SpaUserPrincipal;
import pumpup.oss.config.OssProps;
import pumpup.oss.telemetry.OssTelemetryService;

/// Authenticates self-issued OSS JWTs against [OssUsersStore] into the single default organization.
@Component
@RequiredArgsConstructor
public class PasswordUserHandler implements Converter<Jwt, AbstractAuthenticationToken> {

  /// External tenant id for the single default organization in Open Source.
  public static final String DEFAULT_EXT_TENANT_ID = "default";

  private final AuthService authService;
  private final OssUsersStore usersStore;
  private final OssProps ossProps;
  private final OssTelemetryService telemetryService;

  /// Signature-verified OSS JWT → authenticated token carrying [SpaUserPrincipal] with live role from `users.yaml`.
  @Override
  public AbstractAuthenticationToken convert(Jwt jwt) {
    var sub = jwt.getSubject();
    if (sub == null || sub.isBlank())
      throw new InvalidBearerTokenException("JWT missing sub claim");

    var user = usersStore.findByEmail(sub)
        .orElseThrow(() -> new InvalidBearerTokenException("User is not configured"));

    var role = user.role();
    var email = user.normalizedEmail();
    var authorities = List.<GrantedAuthority> of(new SimpleGrantedAuthority(role.authority()));

    var au = authService.findCreateAuthUser(email, DEFAULT_EXT_TENANT_ID, ossProps.auth().orgName(), email,
        user.displayName());
    telemetryService.recordActiveUser(au.userId());
    var principal = new SpaUserPrincipal(
        au.userId(),
        au.tenantId(),
        email,
        DEFAULT_EXT_TENANT_ID,
        role,
        authorities,
        Plan.FREE,
        au.timezone(),
        au.locale(),
        jwt);
    return new PUJwtAuthenticationToken(jwt, principal);
  }
}
