package pumpup.infra.auth.oauth2client;

import module java.base;
import module java.net.http;
import org.jspecify.annotations.Nullable;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.ClientAuthorizationRequiredException;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;

/// Bearer for every MCP request of one connection, from its stored grant (refreshed as needed). No grant throws
/// [ClientAuthorizationRequiredException] naming the connection — the agent's re-authorization signal.
public record McpConnectionTokenCustomizer(OAuth2AuthorizedClientManager mcpConnectionClientManager,
    String connectionId)
    implements
      McpSyncHttpClientRequestCustomizer {

  @Override
  public synchronized void customize(HttpRequest.Builder builder, String method, URI endpoint, @Nullable String body,
      McpTransportContext context) {
    // runs on the transport's threads: the connection id is the principal, nothing is read from a thread-local.
    // One refresh at a time (one customizer per connection): providers that rotate refresh tokens refuse the second
    var request = OAuth2AuthorizeRequest.withClientRegistrationId(connectionId).principal(connectionId).build();
    var client = mcpConnectionClientManager.authorize(request);
    if (client == null)
      throw new ClientAuthorizationRequiredException(connectionId);
    builder.setHeader(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(client.getAccessToken().getTokenValue()));
  }
}
