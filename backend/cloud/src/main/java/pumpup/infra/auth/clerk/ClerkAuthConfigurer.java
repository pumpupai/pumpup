package pumpup.infra.auth.clerk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import pumpup.controlplane.contract.ClerkJwtSupport;
import pumpup.infra.auth.SpaAuthConfigurer;

/// Cloud SPA auth configurer: Clerk JWKS decoder (issuer-pinned) paired with [SpaUserHandler].
@Configuration(proxyBeanMethods = false)
public class ClerkAuthConfigurer {

  /// SPA-chain decoder: Clerk session tokens (`typ: JWT`) from the instance JWKS (lazy fetch), issuer-pinned.
  @Bean
  public JwtDecoder spaJwtDecoder(
      @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
      @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
    return ClerkJwtSupport.mkJwtDecoder(jwkSetUri, issuer);
  }

  /// Wires the Clerk [JwtDecoder] and [SpaUserHandler] into `AuthConfig`'s SPA filter chain.
  @Bean
  public SpaAuthConfigurer spaAuthConfigurer(JwtDecoder spaJwtDecoder, SpaUserHandler spaUserHandler) {
    return new SpaAuthConfigurer() {
      @Override
      public JwtDecoder spaJwtDecoder() {
        return spaJwtDecoder;
      }

      @Override
      public Converter<Jwt, AbstractAuthenticationToken> spaJwtAuthenticationConverter() {
        return spaUserHandler;
      }
    };
  }
}
