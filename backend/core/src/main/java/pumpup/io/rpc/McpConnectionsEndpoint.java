package pumpup.io.rpc;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import pumpup.core.integration.McpConnectionService;
import pumpup.core.integration.McpProviders;
import pumpup.core.integration.McpUrls;
import pumpup.domain.auth.AuthService;
import pumpup.common.auth.Role;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.auth.RequiresRole;
import pumpup.infra.auth.oauth2client.InMemoryAuthorizationRequestRepository;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.CommonDto.UrlResp;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectHeaderInput;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectStartInput;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectStartResult;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectionRow;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectionListResult;
import pumpup.io.rpc.dto.McpConnectionDto.McpProviderListResult;
import pumpup.io.rpc.dto.McpConnectionDto.McpReplaceHeaderInput;
import pumpup.io.rpc.dto.RpcDtoMapper;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `mcpConnections.*` — the settings page's MCP connections: the list, the mutations that hand the browser a
/// provider consent URL (the billing-portal `UrlResp` precedent; the consent runs in a popup that lands on
/// `/connect/done`), and the header (API-key) ones.
@Service
@RpcEndpoint(prefix = "mcpConnections", surface = "spa")
@RequiredArgsConstructor
public class McpConnectionsEndpoint implements RpcBean {

  private final McpConnectionRepository mcpConnectionRepository;
  private final McpConnectionService mcpConnectionService;
  private final AuthService authService;
  private final RpcDtoMapper mapper;
  private final OAuth2AuthorizationRequestResolver resolver;
  private final InMemoryAuthorizationRequestRepository pendingRequests;
  private final McpUrls mcpUrls;

  /// `mcpConnections.list` — the tenant's connections with who connected them. Query, no role gate.
  @Query
  public McpConnectionListResult list(Unit in) {
    var connections = mcpConnectionRepository.findAll();
    var ids = connections.stream().map(McpConnection::connectedBy).distinct().toList();
    var names = authService.findDisplayNames(ids);
    var items = connections.stream()
        .map(c -> mapper.toMcpConnectionRow(c, names.get(c.connectedBy())))
        .toList();
    return new McpConnectionListResult(items);
  }

  /// `mcpConnections.providers` — the MCP servers we list, for the picker. Query, no role gate; HTTP-cached
  /// ([pumpup.infra.config.WebConfig]).
  @Query
  public McpProviderListResult providers(Unit in) {
    return new McpProviderListResult(McpProviders.PROVIDERS);
  }

  /// `mcpConnections.connectStart` — registers a new connection and returns its id and the provider's consent URL
  /// for the browser to navigate to. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public McpConnectStartResult connectStart(McpConnectStartInput in) {
    mcpUrls.assertPublicHttps(in.mcpUrl());
    var connection = mcpConnectionService.connectWithOAuth(in.provider(), in.mcpUrl());
    var url = mkConsentUrl(connection);
    return new McpConnectStartResult(connection.id(), url);
  }

  /// The provider URL of Spring's consent request for the connection (PKCE, `state`, `resource`), parked for the
  /// callback.
  private String mkConsentUrl(McpConnection connection) {
    // Spring's resolver and store take the servlet pair; procedures run on the request thread
    var servlet = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
    var request = servlet.getRequest();
    var response = Objects.requireNonNull(servlet.getResponse());
    // null only for an unknown registration id, and this connection is registered
    var authRequest = Objects.requireNonNull(resolver.resolve(request, connection.id().toHexString()));
    pendingRequests.saveAuthorizationRequest(authRequest, request, response);
    return authRequest.getAuthorizationRequestUri();
  }

  /// `mcpConnections.reconnect` — a fresh consent for an existing connection (expired or revoked grant).
  /// Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public UrlResp reconnect(IdWrapper in) {
    var connection = mcpConnectionService.reconnect(in.id());
    var url = mkConsentUrl(connection);
    return new UrlResp(url);
  }

  /// `mcpConnections.connectWithHeader` — a connection keyed by a static header, live at once. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public McpConnectionRow connectWithHeader(McpConnectHeaderInput in) {
    mcpUrls.assertPublicHttps(in.mcpUrl());
    var connection = mcpConnectionService.connectWithHeader(in.provider(), in.mcpUrl(), in.header());
    return mkRow(connection);
  }

  /// `mcpConnections.connectWithoutAuth` — a connection that sends no auth, live at once. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public McpConnectionRow connectWithoutAuth(McpConnectStartInput in) {
    mcpUrls.assertPublicHttps(in.mcpUrl());
    var connection = mcpConnectionService.connectWithoutAuth(in.provider(), in.mcpUrl());
    return mkRow(connection);
  }

  /// `mcpConnections.replaceHeader` — a new header for a header connection. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public McpConnectionRow replaceHeader(McpReplaceHeaderInput in) {
    var connection = mcpConnectionService.replaceHeader(in.id(), in.header());
    return mkRow(connection);
  }

  /// The connection's settings row, with who connected it.
  private McpConnectionRow mkRow(McpConnection connection) {
    var names = authService.findDisplayNames(List.of(connection.connectedBy()));
    return mapper.toMcpConnectionRow(connection, names.get(connection.connectedBy()));
  }

  /// `mcpConnections.disconnect` — hard delete. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public IdWrapper disconnect(IdWrapper in) {
    mcpConnectionService.disconnect(in.id());
    return in;
  }
}
