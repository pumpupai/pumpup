package pumpup.infra.auth.oauth2client;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.InvalidResourceException;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.McpMetadata;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.McpMetadataDiscoveryService;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.ProtectedResourceMetadata;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.WwwAuthenticateParameters;
import org.springaicommunity.mcp.security.common.url.UrlValidator;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/// [McpMetadataDiscoveryService] that also connects servers upstream rejects: a resource id that is a prefix of
/// the MCP URL (Airtable, Vanta, …), and no resource metadata at all (Atlassian, Intercom: the AS is the origin).
public class LenientMcpMetadataDiscoveryService extends McpMetadataDiscoveryService {

  public LenientMcpMetadataDiscoveryService(RestClient restClient, UrlValidator urlValidator) {
    super(restClient, urlValidator);
    setProtectedResourceValidator(ctx -> {
      var resource = ctx.metadata().resource();
      if (!ctx.mcpServerUrl().startsWith(resource)) {
        throw new InvalidResourceException(
            "Resource [%s] is not a prefix of MCP server URL [%s]".formatted(resource, ctx.mcpServerUrl()));
      }
    });
  }

  @Override
  public McpMetadata getMcpMetadata(String mcpServerUrl, @Nullable WwwAuthenticateParameters wwwAuthenticate) {
    try {
      return super.getMcpMetadata(mcpServerUrl, wwwAuthenticate);
    } catch (IllegalStateException ex) {
      if (ex.getCause() instanceof InvalidResourceException)
        throw ex;
      // no resource metadata published → 2025-03 discovery (the origin is the authorization server)
      var origin = UriComponentsBuilder.fromUriString(mcpServerUrl).replacePath(null).replaceQuery(null).toUriString();
      return new McpMetadata(wwwAuthenticate, new ProtectedResourceMetadata(mcpServerUrl, List.of(origin), List.of()));
    }
  }
}
