package pumpup.core.integration;

import module java.base;
import module java.net.http;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import com.github.benmanes.caffeine.cache.CacheLoader;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.customizer.McpHttpClientTransportAuthorizationErrorHandler;
import io.modelcontextprotocol.spec.McpSchema;
import org.bson.types.ObjectId;
import org.springaicommunity.mcp.security.client.sync.oauth2.http.client.OAuth2SyncAuthorizationErrorHandler;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.McpOAuth2ClientManager;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.mcp.ToolContextToMcpMetaConverter;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.ClientAuthorizationRequiredException;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions;
import pumpup.common.types.Wrappers.Pair;
import pumpup.core.integration.McpExceptions.ConnectionsFailedException;
import pumpup.core.integration.McpExceptions.ConnectionsUnauthorizedException;
import pumpup.domain.project.Project;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.Auth.None;
import pumpup.domain.integration.McpConnection.Auth.OAuth;
import pumpup.domain.integration.McpConnection.Auth.Registering;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.auth.oauth2client.McpConnectionAuthorizedClientService;
import pumpup.infra.auth.oauth2client.McpConnectionTokenCustomizer;
import pumpup.infra.config.components.EnvService;

/// The agent's tools from a project's bound MCP connections. One client and tool-callback provider per MCP
/// connection, shared by every run in the JVM: built on first use, closed after an hour idle.
@Slf4j
@Service
@RequiredArgsConstructor
public class McpConnectionToolsService {

  static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(90);
  static final McpSchema.Implementation CLIENT_INFO = McpSchema.Implementation.builder("pump-up", "1").build();
  /// [tmp slack] The sandbox env var with the Slack connection's token, read by `slackcli` (pumpupai/monorepo#250).
  public static final String SLACK_TOKEN = "SLACKCLI_TOKEN";

  private final McpConnectionRepository mcpConnections;
  private final OAuth2AuthorizedClientManager mcpConnectionClientManager;
  private final McpOAuth2ClientManager clientManager;
  private final McpConnectionAuthorizedClientService authorizedClients;
  private final EnvService envService;

  /// A turn's MCP tools: the MCP connections whose tools loaded (for the prompt), and all their tools.
  @SuppressWarnings("ArrayRecordComponent") // never compared; Spring AI takes the array
  public record McpTools(List<McpConnection> mcpConnections, ToolCallback[] callbacks) {
  }

  /// An MCP connection's tool-callback provider and the client under it, kept so eviction can close the client.
  private record CachedProvider(SyncMcpToolCallbackProvider provider, McpSyncClient client) {
  }

  /// MCP connection id → its cached provider, which keeps the tool list it fetched; a daily refresh makes it fetch
  /// again over the same client.
  private final LoadingCache<ObjectId, CachedProvider> providers = Caffeine.newBuilder()
      .expireAfterAccess(Duration.ofHours(1))
      .refreshAfterWrite(Duration.ofHours(24))
      // evictions only: a refresh keeps the same client in use
      .<ObjectId, CachedProvider> evictionListener(
          (_, cached, _) -> Optional.ofNullable(cached).ifPresent(c -> c.client().closeGracefully()))
      .build(new CacheLoader<>() {
        // The MCP connection's client and a provider over it, named `<label>_<tool>`; no I/O until first use.
        @Override
        public CachedProvider load(ObjectId id) {
          var mcpConnection = mcpConnections.findByIdThrow(id);
          var label = mcpConnection.label();
          var client = mkClient(mcpConnection);
          var provider = SyncMcpToolCallbackProvider.builder()
              .mcpClients(client)
              .toolNamePrefixGenerator((_, tool) -> "%s_%s".formatted(label, McpToolUtils.format(tool.name())))
              // the default copies our whole tool context (project, agent, run, call state) into the provider's `_meta`
              .toolContextToMcpMetaConverter(ToolContextToMcpMetaConverter.noOp())
              .build();
          return new CachedProvider(provider, client);
        }

        // Keep the provider and its client; only the tool list is fetched again.
        @Override
        public CachedProvider reload(ObjectId id, CachedProvider old) {
          old.provider().invalidateCache();
          return old;
        }
      });

  /// The tools of the project's MCP connections. Throws [ConnectionsUnauthorizedException] for any not `ACTIVE` or
  /// refused authorization now (then marked `REAUTH_REQUIRED`), else [ConnectionsFailedException] for any whose
  /// tools failed to load. With `skipFailures`, both are left out instead.
  @SneakyThrows // InterruptedException: the run loop's own interrupt, on shutdown
  public McpTools loadTools(Project project, boolean skipFailures) {
    // tenant-scoped load: an id from another tenant, or a deleted MCP connection, yields nothing
    var bound = mcpConnections.findAllById(project.mcpConnections());
    var unauthorized = new ArrayList<>(bound.stream().filter(Predicate.not(McpConnection::isActive)).toList());
    var active = bound.stream().filter(McpConnection::isActive)
        // [tmp slack] Slack is reached through the sandbox CLI until the Marketplace listing (pumpupai/monorepo#250)
        .filter(Predicate.not(McpConnection::isSlack))
        .toList();
    // fetch the uncached tool lists in parallel: ~0.5 s each on a first use, nothing once cached
    var joiner = StructuredTaskScope.Joiner.<ToolCallback[]> allUntil(_ -> false);
    try (var scope = StructuredTaskScope.open(joiner)) {
      var subtasks = active.stream()
          .map(c -> new Pair<>(c, scope.fork(() -> providers.get(c.id()).provider().getToolCallbacks())))
          .toList();
      scope.join();
      var loaded = new ArrayList<McpConnection>();
      var callbacks = new ArrayList<ToolCallback>();
      var failed = new ArrayList<Pair<McpConnection, Throwable>>();
      subtasks.forEach(s -> {
        var subtask = s.second();
        switch (subtask.state()) {
          case SUCCESS -> {
            loaded.add(s.first());
            callbacks.addAll(List.of(subtask.get()));
          }
          // an auth failure needs an admin; anything else is the provider down, or refusing our requests
          case FAILED -> {
            switch (findAuthorizationFailure(subtask.exception()).isPresent()) {
              case true -> unauthorized.add(authorizedClients.markReauthRequired(s.first().id()));
              case false -> failed.add(new Pair<>(s.first(), subtask.exception()));
            }
          }
          case UNAVAILABLE -> throw new IllegalStateException("allUntil left a subtask unfinished");
        }
      });
      // ERROR, so GCP Error Reporting groups it and notifies us; the assistant path has no other signal
      failed.forEach(f -> log.error("mcp connection {} tools failed to load", f.first().id(), f.second()));
      if (!skipFailures) {
        if (!unauthorized.isEmpty())
          throw new ConnectionsUnauthorizedException(unauthorized);
        // the run loop retries the turn, then ends the run ERROR
        if (!failed.isEmpty())
          throw new ConnectionsFailedException(failed);
      }
      return new McpTools(loaded, callbacks.toArray(ToolCallback[]::new));
    }
  }

  /// [tmp slack] The access token of the project's bound Slack connection, for the sandbox CLI
  /// (pumpupai/monorepo#250). A refused one marks the connection and throws [ConnectionsUnauthorizedException].
  public Optional<String> findSlackToken(Project project) {
    return mcpConnections.findAllById(project.mcpConnections()).stream()
        .filter(McpConnection::isSlack)
        .findFirst()
        .map(this::authorizeSlack);
  }

  /// [tmp slack] The Slack connection's access token from its stored grant, refreshed as needed.
  private String authorizeSlack(McpConnection slack) {
    var id = slack.id().toHexString();
    var request = OAuth2AuthorizeRequest.withClientRegistrationId(id).principal(id).build();
    try {
      var client = mcpConnectionClientManager.authorize(request);
      if (client == null)
        throw new ClientAuthorizationRequiredException(id);
      return client.getAccessToken().getTokenValue();
    } catch (RuntimeException e) {
      // only an admin can fix it: mark and stop the run, as loadTools does; anything else is the provider down
      var failure = findAuthorizationFailure(e);
      if (failure.isEmpty())
        throw e;
      throw new ConnectionsUnauthorizedException(List.of(authorizedClients.markReauthRequired(slack.id())));
    }
  }

  /// An MCP client for the MCP connection; it connects on its first request.
  private McpSyncClient mkClient(McpConnection mcpConnection) {
    var id = mcpConnection.id().toHexString();
    var url = mcpConnection.mcpUrl();
    // HTTP work runs on virtual threads, not the JDK client's platform worker pool
    var http = HttpClient.newBuilder().executor(Executors.newVirtualThreadPerTaskExecutor());
    // endpoint = the full saved URL (bare host, query and all): the builder rejects "" and would default to `/mcp`
    var transport = HttpClientStreamableHttpTransport.builder(url)
        .endpoint(url)
        .clientBuilder(http)
        // the SDK sends `application/json; charset=utf-8`; Superhuman accepts only the bare type (415)
        .addHttpRequestCustomizer((builder, _, _, _, _) -> builder.setHeader("Content-Type", "application/json"));
    McpHttpClientTransportAuthorizationErrorHandler.Sync errors = switch (mcpConnection.auth()) {
      // a connection still registering is PENDING, so no turn loads it
      case OAuth _,Registering _ -> {
        transport.addHttpRequestCustomizer(new McpConnectionTokenCustomizer(mcpConnectionClientManager, id));
        // the library throws on a 401, or a 403 insufficient_scope, with a challenge; an unchallenged 401 falls
        // through to ours, an unchallenged 403 stays a tool error. The registration exists, so none runs
        var oauthErrors = new OAuth2SyncAuthorizationErrorHandler(clientManager, id);
        // no web request on an agent's thread: without a base URL the handler skips every 401
        oauthErrors.setBaseUrl(envService.getServerDomain());
        var unauthorized = mkUnauthorizedHandler(id);
        yield (request, response, context) -> oauthErrors.handle(request, response, context)
            || unauthorized.handle(request, response, context);
      }
      case StaticHeader h -> {
        transport.addHttpRequestCustomizer((builder, _, _, _, _) -> builder.setHeader(h.name(), h.value()));
        yield mkUnauthorizedHandler(id);
      }
      // no key to replace: a 401 is a tool error
      case None _ -> (_, _, _) -> false;
    };
    transport.authorizationErrorHandler(McpHttpClientTransportAuthorizationErrorHandler.fromSync(errors));
    return McpClient.sync(transport.build()).requestTimeout(REQUEST_TIMEOUT).clientInfo(CLIENT_INFO).build();
  }

  /// A 401 needs an admin to reconnect or give a new key; a 403 is a tool error.
  private static McpHttpClientTransportAuthorizationErrorHandler.Sync mkUnauthorizedHandler(String id) {
    return (_, info, _) -> {
      if (info.statusCode() == HttpStatus.UNAUTHORIZED.value())
        throw new ClientAuthorizationRequiredException(id);
      return false;
    };
  }

  /// The failure in `e`'s cause chain, at any depth, that only an admin can fix: no grant, a 401 to an OAuth or
  /// API-key connection, a challenged 403, or a refused refresh. `initialize` wraps it, a live session does not.
  public static Optional<ClientAuthorizationException> findAuthorizationFailure(Throwable e) {
    return Exceptions.findCause(e, ClientAuthorizationException.class)
        // a refused refresh is `invalid_grant`, or RFC 8707's `invalid_target` (Featurebase);
        // any other refresh failure (a token endpoint 5xx, a timeout) is the provider being down
        .filter(f -> f instanceof ClientAuthorizationRequiredException
            || OAuth2ErrorCodes.INVALID_GRANT.equals(f.getError().getErrorCode())
            || "invalid_target".equals(f.getError().getErrorCode()));
  }

  /// Drops the MCP connection's client, so the next turn builds one from the stored connection.
  public void evict(ObjectId id) {
    // the eviction listener skips an explicit removal, so close the client here
    Optional.ofNullable(providers.asMap().remove(id)).ifPresent(c -> c.client().closeGracefully());
  }
}
