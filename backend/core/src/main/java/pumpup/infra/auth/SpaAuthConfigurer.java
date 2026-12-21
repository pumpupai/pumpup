package pumpup.infra.auth;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/// Supplies the SPA JWT decoder and principal converter (an external auth provider, or `users.yaml` password auth
/// in OSS).
public interface SpaAuthConfigurer {

  /// Decoder that verifies SPA session JWTs.
  JwtDecoder spaJwtDecoder();

  /// Converter turning a verified JWT into an authenticated [AbstractAuthenticationToken].
  Converter<Jwt, AbstractAuthenticationToken> spaJwtAuthenticationConverter();
}
