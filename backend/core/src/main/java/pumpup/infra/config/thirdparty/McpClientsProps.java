package pumpup.infra.config.thirdparty;

import module java.base;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/// Pre-registered OAuth apps for MCP providers with no CIMD or DCR (`app.mcp.clients`), keyed by client key.
/// Assumed present; the env files override only each client's id and secret.
@ConfigurationProperties(prefix = "app.mcp")
public record McpClientsProps(Map<String, Client> clients) {

  /// The server entry whose URL is `mcpUrl`, with its client; empty when no registered client serves it.
  public Optional<Match> findServer(String mcpUrl) {
    return clients.entrySet().stream()
        .flatMap(c -> c.getValue().servers().values().stream()
            .filter(s -> s.url().equals(mcpUrl))
            .map(s -> new Match(c.getKey(), c.getValue(), s)))
        .findFirst();
  }

  /// One provider's OAuth app.
  ///
  /// @param clientAuthenticationMethod How the token request sends the secret: `client_secret_basic` or `_post`.
  /// @param authorizeParams Extra consent-request parameters (Google: `access_type`, `prompt` for a refresh token).
  /// @param servers MCP servers served by this app, keyed by the SPA provider key.
  public record Client(
      String clientId,
      String clientSecret,
      ClientAuthenticationMethod clientAuthenticationMethod,
      String authorizationUri,
      String tokenUri,
      Map<String, String> authorizeParams,
      Map<String, Server> servers) {
  }

  public record Server(String url, List<String> scopes) {
  }

  /// A server entry together with the client that serves it.
  public record Match(String clientKey, Client client, Server server) {
  }
}
