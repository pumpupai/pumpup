package pumpup.infra.config;

import module java.base;
import module java.net.http;

import org.bson.types.ObjectId;
import org.springaicommunity.mcp.security.client.sync.oauth2.McpResourceAuthorizationRequestCustomizer;
import org.springaicommunity.mcp.security.client.sync.oauth2.McpResourceParametersConverter;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.McpMetadataDiscoveryService;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.DelegatingMcpOAuth2ClientManager;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.McpOAuth2ClientManager;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.cimd.CimdMcpOAuth2ClientManager;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.dcr.DcrMcpOAuth2ClientManager;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.dcr.DynamicClientRegistrationService;
import org.springaicommunity.mcp.security.common.url.UrlValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import pumpup.core.integration.McpUrls;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.auth.oauth2client.McpConnectionRegistrationRepository;
import pumpup.infra.auth.oauth2client.LenientMcpMetadataDiscoveryService;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.thirdparty.McpClientsProps;

import static pumpup.common.Utils.mapIfNonNullDefault;

/// MCP-client OAuth beans (`mcp-client-security` + Spring Security): discovery and the CIMD-then-DCR manager over
/// the connection store, the consent request builder, and the off-request client manager — all called by our code.
@Configuration
public class McpClientOAuthConfig {

  /// A public https URL everywhere the library fetches (discovery, issuer, endpoints, DCR); tests run a fake server
  /// on localhost.
  @Bean
  public UrlValidator mcpUrlValidator(McpUrls mcpUrls) {
    // not the library's https-only check: a provider's metadata could point us at a private address in our network
    return uri -> mcpUrls.assertPublicHttps(uri.toString());
  }

  /// The client for the probe, discovery and DCR: the JDK factory, because HttpComponents caps a header line
  /// below what some providers send (monday.com: an 11 KB CSP). The library's token client is its own.
  @Bean
  public RestClient mcpRestClient() {
    var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    var factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(Duration.ofSeconds(15));
    return RestClient.builder().requestFactory(factory).build();
  }

  /// The security configurer and the managers pick this bean up (lenient discovery, see the class).
  @Bean
  public McpMetadataDiscoveryService mcpMetadataDiscovery(RestClient mcpRestClient, UrlValidator mcpUrlValidator) {
    return new LenientMcpMetadataDiscoveryService(mcpRestClient, mcpUrlValidator);
  }

  /// Registers our client by the spec's order: CIMD when the authorization server supports it, else DCR.
  @Bean
  public McpOAuth2ClientManager mcpClientManager(McpMetadataDiscoveryService discovery,
      McpConnectionRegistrationRepository registrations, RestClient mcpRestClient, UrlValidator mcpUrlValidator,
      EnvService envService) {
    var cimd = new CimdMcpOAuth2ClientManager(discovery, registrations, mcpUrlValidator);
    var registrationService = new DynamicClientRegistrationService(mcpRestClient, mcpUrlValidator);
    var dcr = new DcrMcpOAuth2ClientManager(registrations, registrationService, discovery, mcpUrlValidator);
    // a public client, named as the CIMD document names us
    dcr.setRegistrationRequestCustomizer(builder -> builder
        .tokenEndpointAuthMethod(ClientAuthenticationMethod.NONE)
        .clientName("Pump Up")
        .clientUri(envService.getAppDomain()));
    return new DelegatingMcpOAuth2ClientManager(cimd, dcr);
  }

  /// Builds the consent request (PKCE, `state`, `resource`, a config client's `authorize-params`) for
  /// `resolve(request, connectionId)` from the RPC that starts a connect; the SPA navigates to the URL this yields.
  @Bean
  public OAuth2AuthorizationRequestResolver connectionAuthorizationRequestResolver(
      McpConnectionRegistrationRepository registrations, McpConnectionRepository mcpConnections,
      McpClientsProps mcpClients, EnvService envService) {
    var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations,
        OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
    // PKCE for every client (MCP mandates it; Spring defaults it for public clients only) plus `resource`
    var resource = new McpResourceAuthorizationRequestCustomizer(registrations);
    resolver.setAuthorizationRequestCustomizer(builder -> {
      OAuth2AuthorizationRequestCustomizers.withPkce().accept(builder);
      resource.accept(builder);
      var built = builder.build();
      var registrationId = (String) built.getAttribute(OAuth2ParameterNames.REGISTRATION_ID);
      var connection = mcpConnections.findByIdThrow(new ObjectId(Objects.requireNonNull(registrationId)));
      var registration = connection.requireOAuth().registration();
      // a config client adds its provider's own consent params (Google: offline access, forced consent)
      var clientParams = mapIfNonNullDefault(registration.clientKey(),
          k -> mcpClients.clients().get(k).authorizeParams(), Map.<String, String> of());
      builder.additionalParameters(params -> params.putAll(clientParams));
      // prefix `state` with the tenant slug so the Control Plane relay knows which pod to redirect back to
      if (registration.clientKey() != null && envService.isCloudEnv()) {
        var host = URI.create(envService.getServerDomain()).getHost();
        var slug = host.split("\\.")[0];
        builder.state("%s.%s".formatted(slug, built.getState()));
      }
    });
    return resolver;
  }

  /// Token source for the agent's MCP calls: `authorize(withClientRegistrationId(id).principal(id))` off any
  /// thread, refreshing through the stored grant. Its default failure handler removes the grant on `invalid_grant`.
  @Bean
  public OAuth2AuthorizedClientManager mcpConnectionClientManager(McpConnectionRegistrationRepository registrations,
      McpConnectionAuthorizedClientService authorizedClients) {
    var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
    // `resource` on the refresh too, as on the code exchange: Featurebase refuses a refresh without it
    // (spring-ai-community/mcp-security#124)
    var refreshClient = new RestClientRefreshTokenTokenResponseClient();
    refreshClient.addParametersConverter(new McpResourceParametersConverter<>(registrations));
    var provider = OAuth2AuthorizedClientProviderBuilder.builder().authorizationCode()
        .refreshToken(c -> c.accessTokenResponseClient(refreshClient)).build();
    manager.setAuthorizedClientProvider(provider);
    return manager;
  }
}
