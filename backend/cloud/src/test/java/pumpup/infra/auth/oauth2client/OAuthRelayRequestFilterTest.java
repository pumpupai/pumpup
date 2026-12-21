package pumpup.infra.auth.oauth2client;

import module java.base;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OAuthRelayRequestFilterTest {

  static final String RELAY = "https://cloud.pumpup.com";
  static final String POD = "https://acme.pumpup.com";
  static final String CALLBACK = "/authorize/oauth2/code/fake";

  /// A relayed callback reaches the chain with the relay origin, and the chain's redirect to the relay origin goes
  /// to the pod origin.
  @Test
  void relayedCallbackSeesRelayOriginAndRedirectsToPod() throws Exception {
    var filter = new OAuthRelayRequestFilter(RELAY, POD, Set.of("fake"));
    var request = new MockHttpServletRequest("GET", CALLBACK);
    request.setScheme("https");
    request.setServerName("acme.pumpup.com");
    request.setServerPort(443);
    request.setParameter("state", "acme.abc");
    var response = new MockHttpServletResponse();
    var seenUrl = new AtomicReference<String>();
    // stands in for Spring's callback filter: reads the request URL, then redirects to its registered redirect URI
    FilterChain chain = (req, res) -> {
      seenUrl.set(((HttpServletRequest) req).getRequestURL().toString());
      ((HttpServletResponse) res).sendRedirect("%s%s?error=access_denied".formatted(RELAY, CALLBACK));
    };

    filter.doFilter(request, response, chain);

    assertEquals(RELAY + CALLBACK, seenUrl.get());
    assertEquals("%s%s?error=access_denied".formatted(POD, CALLBACK), response.getRedirectedUrl());
  }
}
