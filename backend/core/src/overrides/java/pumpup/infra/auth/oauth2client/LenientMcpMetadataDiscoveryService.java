package pumpup.infra.auth.oauth2client;

import module java.base;
import org.jspecify.annotations.Nullable;

import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.McpMetadata;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.McpMetadataDiscoveryService;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.ProtectedResourceMetadata;
import org.springaicommunity.mcp.security.client.sync.oauth2.metadata.WwwAuthenticateParameters;
import org.springaicommunity.mcp.security.common.url.UrlValidator;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import static pumpup.common.Utils.mapIfNonNull;

/// [McpMetadataDiscoveryService] that also connects servers upstream rejects: a resource id that is a prefix of
/// the MCP URL (Airtable, Vanta, …), and no resource metadata at all (Atlassian, Intercom: the AS is the origin).
public class LenientMcpMetadataDiscoveryService extends McpMetadataDiscoveryService {

  private static final String WELL_KNOWN = "/.well-known/oauth-protected-resource";

  public LenientMcpMetadataDiscoveryService(RestClient restClient, UrlValidator urlValidator) {
    super(restClient, urlValidator);
  }

  @Override
  public McpMetadata getMcpMetadata(String mcpServerUrl, @Nullable WwwAuthenticateParameters wwwAuthenticate) {
    // same candidates as upstream (challenge URL, well-known under the path, well-known at the root), prefix-matched
    var uri = UriComponentsBuilder.fromUriString(mcpServerUrl).build();
    var origin = UriComponentsBuilder.fromUriString(mcpServerUrl).replacePath(null).replaceQuery(null).toUriString();
    var path = Objects.requireNonNullElse(uri.getPath(), "");
    var candidates = Stream.of(
        mapIfNonNull(wwwAuthenticate, WwwAuthenticateParameters::getResourceMetadata),
        "%s%s%s".formatted(origin, WELL_KNOWN, path),
        "%s%s".formatted(origin, WELL_KNOWN))
        .filter(Objects::nonNull)
        .distinct()
        .toList();
    // 404 / 401 read as "not published" (upstream), anything else propagates; unpublished → 2025-03 discovery
    var metadata = candidates.stream()
        .map(this::getProtectedResourceMetadata)
        .filter(Objects::nonNull)
        .filter(prm -> mcpServerUrl.startsWith(prm.resource()))
        .findFirst()
        .orElseGet(() -> new ProtectedResourceMetadata(mcpServerUrl, List.of(origin), List.of()));
    return new McpMetadata(wwwAuthenticate, metadata);
  }
}
