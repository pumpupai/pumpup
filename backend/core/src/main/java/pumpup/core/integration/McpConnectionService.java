package pumpup.core.integration;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.McpOAuth2ClientManager;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.ProtocolVersions;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.Registration;
import pumpup.domain.integration.McpConnection.Auth.OAuth;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.thirdparty.McpClientsProps;
import pumpup.infra.config.thirdparty.McpClientsProps.Match;

/// Creates, reconnects and deletes MCP connections. The user's OAuth consent runs through Spring, started from
/// `McpConnectionsEndpoint`.
@Slf4j
@Service
@RequiredArgsConstructor
public class McpConnectionService {

  private final McpConnectionRepository mcpConnections;
  private final McpOAuth2ClientManager clientManager;
  private final EnvService envService;
  private final AnalyticsService analytics;
  private final RestClient mcpRestClient;
  private final ProjectService projectService;
  private final McpClientsProps mcpClients;
  private final McpConnectionToolsService toolsService;
  private final McpConnectionAuthorizedClientService authorizedClients;

  /// Creates a `PENDING` connection to `mcpUrl` (checked at the endpoint), with our client registered, ready for
  /// consent; 400 without MCP OAuth. `provider` is an [McpProviders] key (null for a custom URL) and seeds the label.
  public McpConnection connectWithOAuth(@Nullable String provider, String mcpUrl) {
    var principal = AuthUtils.getPrincipal();
    var label = mkUniqueLabel(McpUrls.mkLabel(provider, mcpUrl));
    var connection = McpConnection.createWithOAuth(label, provider, mcpUrl, principal.userId());
    var inserted = mcpConnections.insert(connection);
    // the registration is keyed by the id, so the row exists before we know the server is usable
    try {
      register(inserted);
    } catch (Exception e) {
      log.warn("MCP connect to {} failed at registration", McpUrls.mkHost(mcpUrl), e);
      mcpConnections.deleteById(inserted.id());
      var reason = Objects.requireNonNullElse(e.getMessage(), e.getClass().getName());
      captureConnectFailed(provider, mcpUrl, reason);
      throw new ValidationException("The MCP server at %s does not support OAuth sign-in: %s".formatted(mcpUrl,
          reason));
    }
    analytics.capture("mcp:connection_connect", Map.of("connection_id", inserted.id().toString(), "mcp_host",
        McpUrls.mkHost(mcpUrl), "provider", Objects.requireNonNullElse(provider, "custom"), "auth", "oauth"));
    // the registration was written through its own load + save
    return mcpConnections.findByIdThrow(inserted.id());
  }

  /// Records a failed connect in analytics, by host only: a URL can carry an API key.
  private void captureConnectFailed(@Nullable String provider, String mcpUrl, String reason) {
    analytics.capture("mcp:connection_connect_failed", Map.of("mcp_host", McpUrls.mkHost(mcpUrl), "provider",
        Objects.requireNonNullElse(provider, "custom"), "reason", reason));
  }

  /// Creates an `ACTIVE` connection that sends `header` on each request. Fails with 400 if the server refuses it.
  public McpConnection connectWithHeader(@Nullable String provider, String mcpUrl, StaticHeader header) {
    testHeader(provider, mcpUrl, header);
    var principal = AuthUtils.getPrincipal();
    var label = mkUniqueLabel(McpUrls.mkLabel(provider, mcpUrl));
    var connection = McpConnection.createWithHeader(label, provider, mcpUrl, header,
        principal.userId());
    return insertActive(connection, "header");
  }

  /// Creates an `ACTIVE` connection that sends no auth. Fails with 400 if the server refuses it.
  public McpConnection connectWithoutAuth(@Nullable String provider, String mcpUrl) {
    testHeader(provider, mcpUrl, null);
    var principal = AuthUtils.getPrincipal();
    var label = mkUniqueLabel(McpUrls.mkLabel(provider, mcpUrl));
    var connection = McpConnection.createWithoutAuth(label, provider, mcpUrl,
        principal.userId());
    return insertActive(connection, "none");
  }

  /// Inserts the tested connection and records the connect.
  private McpConnection insertActive(McpConnection connection, String auth) {
    var inserted = mcpConnections.insert(connection);
    analytics.capture("mcp:connection_connect", Map.of("connection_id", inserted.id().toString(), "mcp_host",
        McpUrls.mkHost(inserted.mcpUrl()), "provider", Objects.requireNonNullElse(inserted.provider(), "custom"),
        "auth", auth));
    return inserted;
  }

  /// Fails with 400, recorded as a failed connect, unless the server accepts a request with `header`.
  private void testHeader(@Nullable String provider, String url, @Nullable StaticHeader header) {
    var failure = findHeaderFailure(url, header);
    failure.ifPresent(reason -> {
      captureConnectFailed(provider, url, reason);
      throw new ValidationException(
          "The MCP server at %s refused the connection (%s). Check the header name and value.".formatted(url, reason));
    });
  }

  /// Why a request with `header` failed; empty when the server answered 2xx.
  private Optional<String> findHeaderFailure(String url, @Nullable StaticHeader header) {
    try {
      var status = postInitialize(url, header).getStatusCode();
      return Optional.of(status).filter(s -> !s.is2xxSuccessful()).map(s -> "HTTP %d".formatted(s.value()));
    } catch (RestClientException | IllegalArgumentException e) {
      // unreachable host, timeout, or a header name the JDK client refuses; the root cause names no URL
      var cause = NestedExceptionUtils.getMostSpecificCause(e);
      return Optional.of(Objects.requireNonNullElse(cause.getMessage(), cause.getClass().getSimpleName()));
    }
  }

  /// The first label from `base`, `base_2`, `base_3`, … that the tenant does not use yet.
  private String mkUniqueLabel(String base) {
    var taken = mcpConnections.findByLabelStartingWith(base).stream().map(McpConnection::label)
        .collect(Collectors.toSet());
    var suffixed = IntStream.iterate(2, i -> i + 1).mapToObj(i -> "%s_%d".formatted(base, i));
    return Stream.concat(Stream.of(base), suffixed).filter(Predicate.not(taken::contains)).findFirst().orElseThrow();
  }

  /// Registers our OAuth client for the connection: the config client for its URL if there is one, else a dynamic
  /// one.
  private void register(McpConnection connection) {
    var match = mcpClients.findServer(connection.mcpUrl()).orElse(null);
    switch (match) {
      case Match(var clientKey, var client, var server) -> {
        // no probe, no discovery: each provider's RFC 9728 `resource` is the MCP URL itself
        var registration = new Registration(client.clientId(), client.clientSecret(),
            client.clientAuthenticationMethod().getValue(), server.scopes(), client.authorizationUri(),
            client.tokenUri(), connection.mcpUrl(), clientKey);
        mcpConnections.updateById(connection.id(), c -> c.withAuth(new OAuth(registration, null)));
      }
      case null -> registerDynamically(connection);
    }
  }

  /// Registers our client with the server's authorization server, by CIMD if it supports it, else by DCR.
  @SneakyThrows // neither CIMD nor DCR: caught by connectWithOAuth; already exists: can't trip on a fresh row
  private void registerDynamically(McpConnection connection) {
    var url = connection.mcpUrl();
    // we probe, not the manager: some servers (Apollo) answer the library's bodiless probe with 400
    var challenge = probe(url);
    clientManager.registerClient(connection.id().toHexString(), url, challenge, envService.getServerDomain());
  }

  /// The server's bearer challenge, or `""` if its 401 has none. Fails if the server does not answer 401, because it
  /// then does not use OAuth.
  private String probe(String url) {
    var response = postInitialize(url, null);
    var status = response.getStatusCode();
    if (!status.isSameCodeAs(HttpStatus.UNAUTHORIZED))
      throw new IllegalStateException("answers HTTP %s instead of a bearer challenge".formatted(status));
    return Objects.requireNonNullElse(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE), "");
  }

  /// Sends an MCP `initialize` request, with `header` if set, and returns the response whatever its status.
  private ResponseEntity<Void> postInitialize(String url, @Nullable StaticHeader header) {
    // a real request: some servers (Apollo) answer a bodiless POST with 400 instead of the challenge
    var params = new McpSchema.InitializeRequest(ProtocolVersions.MCP_2025_11_25,
        McpSchema.ClientCapabilities.builder().build(), McpConnectionToolsService.CLIENT_INFO, null);
    var body = new McpSchema.JSONRPCRequest(McpSchema.METHOD_INITIALIZE, 1, params);
    return mcpRestClient.post().uri(url)
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
        .headers(h -> Optional.ofNullable(header).ifPresent(sh -> h.set(sh.name(), sh.value())))
        .body(body)
        .retrieve()
        .onStatus(_ -> true, (_, _) -> {
        })
        .toBodilessEntity();
  }

  /// Prepares an OAuth connection for a new consent. The caller becomes `connectedBy`, because their consent gives
  /// the next grant.
  public McpConnection reconnect(ObjectId id) {
    var userId = AuthUtils.getPrincipal().userId();
    return mcpConnections.updateById(id, c -> c.withConnectedBy(userId));
  }

  /// The connections bound to `project` that are not `ACTIVE`; a deleted id is not one. Any of them stops the
  /// project's runs.
  public List<McpConnection> findUnauthorizedConnections(Project project) {
    return mcpConnections.findAllById(project.mcpConnections()).stream()
        .filter(Predicate.not(McpConnection::isActive))
        .toList();
  }

  /// Gives a header connection a new header and makes it `ACTIVE` again; the caller becomes `connectedBy`. Fails
  /// with 400 for an OAuth or no-auth connection, or if the server refuses the header.
  public McpConnection replaceHeader(ObjectId id, StaticHeader header) {
    var connection = mcpConnections.findByIdThrow(id);
    if (!(connection.auth() instanceof StaticHeader))
      throw new ValidationException("Only an API-key connection has a header to replace.");
    testHeader(connection.provider(), connection.mcpUrl(), header);
    var userId = AuthUtils.getPrincipal().userId();
    var updated = authorizedClients.replaceHeader(id, header, userId);
    // the cached client still sends the old header
    toolsService.evict(id);
    return updated;
  }

  /// Deletes the connection, unless a project uses it. Nothing is revoked at the provider.
  public void disconnect(ObjectId id) {
    var connection = mcpConnections.findByIdThrow(id);
    projectService.requireConnectionUnused(id);
    mcpConnections.delete(connection);
    analytics.capture("mcp:connection_disconnect",
        Map.of("connection_id", id.toString(), "mcp_host", McpUrls.mkHost(connection.mcpUrl()),
            "provider", Objects.requireNonNullElse(connection.provider(), "custom")));
  }
}
