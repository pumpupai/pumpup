package pumpup.infra.auth.oauth2client;

import module java.base;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.web.filter.OncePerRequestFilter;

/// Rewrites relayed pre-registered MCP OAuth callbacks before Spring's `OAuth2AuthorizationCodeGrantFilter` runs.
///
/// The Control Plane redirects `https://cloud.pumpup.com/authorize/oauth2/code/{key}?...&state={slug}.{rand}` to
/// this tenant pod. Spring compares the incoming request's origin against `authorizationRequest.getRedirectUri()`
/// (`cloud.pumpup.com`) and redirects the browser back to that same `redirectUri` after the code exchange. This
/// filter presents the relay origin to Spring and rewrites Spring's post-exchange redirect back to this pod's origin
/// so the browser lands on [pumpup.io.rest.ConnectLandingController].
public class OAuthRelayRequestFilter extends OncePerRequestFilter {

  private static final String CALLBACK_PREFIX = "/authorize/oauth2/code/";

  private final String relayBaseUrl;
  private final URI relayUri;
  private final String serverDomain;
  private final Set<String> clientKeys;

  public OAuthRelayRequestFilter(String relayBaseUrl, String serverDomain, Set<String> clientKeys) {
    this.relayBaseUrl = relayBaseUrl;
    this.relayUri = URI.create(relayBaseUrl);
    this.serverDomain = serverDomain;
    this.clientKeys = Set.copyOf(clientKeys);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    var path = request.getRequestURI();
    if (!path.startsWith(CALLBACK_PREFIX)
        || request.getParameter(OAuth2ParameterNames.STATE) == null
        || !clientKeys.contains(path.substring(CALLBACK_PREFIX.length()))) {
      filterChain.doFilter(request, response);
      return;
    }

    var port = relayUri.getPort() != -1 ? relayUri.getPort() : ("https".equals(relayUri.getScheme()) ? 443 : 80);
    var wrappedRequest = new HttpServletRequestWrapper(request) {
      @Override
      public String getScheme() {
        return relayUri.getScheme();
      }

      @Override
      public String getServerName() {
        return relayUri.getHost();
      }

      @Override
      public int getServerPort() {
        return port;
      }

      @Override
      public StringBuffer getRequestURL() {
        return new StringBuffer(relayBaseUrl).append(getRequestURI());
      }
    };

    var wrappedResponse = new HttpServletResponseWrapper(response) {
      @Override
      public void sendRedirect(String location) throws IOException {
        var rewritten = location.startsWith(relayBaseUrl)
            ? serverDomain + location.substring(relayBaseUrl.length())
            : location;
        super.sendRedirect(rewritten);
      }
    };

    filterChain.doFilter(wrappedRequest, wrappedResponse);
  }
}
