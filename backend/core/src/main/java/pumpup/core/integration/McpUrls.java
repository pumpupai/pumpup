package pumpup.core.integration;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.springframework.stereotype.Component;
import org.springframework.util.PatternMatchUtils;

import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.infra.config.components.EnvService;

/// Rules for a URL we fetch server-side (an MCP server, `ReadUrl`): where it may point, and an MCP tool-prefix label.
@Component
@RequiredArgsConstructor
public class McpUrls {

  private final EnvService envService;

  /// Rejects anything but a public https URL, unless the host matches `app.core.allowed-private-hosts`
  /// (exact host, `*.suffix`, or `*`) or test mode admits a plain-http loopback host.
  public void assertPublicHttps(String url) {
    try {
      var uri = new URI(url);
      var host = uri.getHost();
      if (host == null)
        throw new ValidationException("The URL must name a host");
      var addresses = List.of(InetAddress.getAllByName(host));
      var isLoopback = envService.inTestMode() && addresses.stream().allMatch(InetAddress::isLoopbackAddress);
      var lowerHost = host.toLowerCase(Locale.ROOT);
      var isAllowedPrivate = envService.config.allowedPrivateHosts().stream()
          .anyMatch(p -> PatternMatchUtils.simpleMatch(p.trim().toLowerCase(Locale.ROOT), lowerHost));
      var scheme = uri.getScheme();
      var allowsHttp = isLoopback || isAllowedPrivate;
      if (allowsHttp && !"https".equals(scheme) && !"http".equals(scheme))
        throw new ValidationException("The URL must be an http or https URL");
      if (!allowsHttp && !"https".equals(scheme))
        throw new ValidationException("The URL must be an https URL");
      // we fetch it server-side, so a private address would let a user reach into our network (loopback,
      // RFC 1918, link-local incl. the cloud metadata host)
      var isPrivate = !allowsHttp && addresses.stream()
          .anyMatch(a -> a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()
              || a.isAnyLocalAddress());
      if (isPrivate)
        throw new ValidationException("The URL must point at a public host");
    } catch (URISyntaxException | UnknownHostException e) {
      throw new ValidationException("The URL is not valid: %s".formatted(e.getMessage()));
    }
  }

  /// The URL's host, the part safe to log or send to analytics: the path or query can carry an API key.
  public static String mkHost(String url) {
    return URI.create(url).getHost();
  }

  /// The tool-prefix slug: an [McpProviders] key, or the second-level host label of a custom URL
  /// (`netlify-mcp.netlify.app` → `netlify`); lower-case `[a-z0-9_]`.
  public static String mkLabel(@Nullable String provider, String url) {
    var base = Objects.requireNonNullElseGet(provider, () -> {
      var parts = URI.create(url).getHost().split("\\.");
      return parts[parts.length - 2];
    });
    return base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "_");
  }
}
