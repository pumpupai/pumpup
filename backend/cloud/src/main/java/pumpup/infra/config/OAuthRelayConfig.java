package pumpup.infra.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import pumpup.infra.auth.oauth2client.OAuthRelayRequestFilter;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.thirdparty.McpClientsProps;

/// Supplies the relay filter that core's MCP consent-callback chain adds when the bean exists.
@Configuration(proxyBeanMethods = false)
@Profile("cloud")
public class OAuthRelayConfig {

  @Bean
  public OAuthRelayRequestFilter oauthRelayFilter(EnvService envService, McpClientsProps mcpClients) {
    var clientKeys = mcpClients.clients().keySet();
    return new OAuthRelayRequestFilter(EnvService.OAUTH_RELAY_BASE_URL, envService.getServerDomain(), clientKeys);
  }

  /// Keeps Spring Boot from also adding the filter to every request: only the callback chain runs it.
  @Bean
  public FilterRegistrationBean<OAuthRelayRequestFilter> oauthRelayRegistration(OAuthRelayRequestFilter filter) {
    var registration = new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }
}
