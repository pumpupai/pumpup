package pumpup.oss.config;

import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/// OSS module configuration: scans `pumpup.oss.config` properties and exposes the
/// short-lived capability-token blob download chain (`/blobs/**`).
@Configuration(proxyBeanMethods = false)
@ConfigurationPropertiesScan("pumpup.oss.config")
public class OssConfig {

  /// Capability-URL downloads on `/blobs/**` — anonymous here because `LocalObjectStore` mints unguessable
  /// short-lived UUID tokens only after `UploadController` enforces project membership.
  @Bean
  @Order(3)
  public SecurityFilterChain localBlobFilterChain(HttpSecurity http) throws Exception {
    return http
        .securityMatcher("/blobs/**")
        .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
        .cors(Customizer.withDefaults())
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .build();
  }
}
