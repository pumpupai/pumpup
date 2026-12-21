package pumpup.oss.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import pumpup.infra.auth.SpaAuthConfigurer;

/// OSS SPA auth configurer: self-issued HS256 [JwtDecoder] paired with [PasswordUserHandler].
@Configuration(proxyBeanMethods = false)
public class PasswordAuthConfigurer {

  /// Wires the local HS256 [JwtDecoder] and [PasswordUserHandler] into `AuthConfig`'s SPA filter chain.
  @Bean
  public SpaAuthConfigurer spaAuthConfigurer(OssJwtService jwtService, PasswordUserHandler userHandler) {
    return new SpaAuthConfigurer() {
      @Override
      public JwtDecoder spaJwtDecoder() {
        return jwtService.jwtDecoder();
      }

      @Override
      public Converter<Jwt, AbstractAuthenticationToken> spaJwtAuthenticationConverter() {
        return userHandler;
      }
    };
  }
}
