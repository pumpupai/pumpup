package pumpup.infra.auth.oauth2client;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import pumpup.BaseIntegrationTest;
import pumpup.core.integration.McpConnectionService;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.config.components.EnvService;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// The consent flow on the real chain: the resolver builds the provider URL (PKCE + `resource`, plus a config
/// client's own parameters) for a stored registration, Spring's callback filter matches it by `state` (also on a
/// config client's fixed callback), both outcomes land in the SPA, the CIMD document is served, and `/rpc` stays gated.
@AutoConfigureMockMvc
class ConnectChainTest extends BaseIntegrationTest {

  static final String MCP_URL = "https://mcp.example/mcp";

  @Autowired
  MockMvc mvc;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  McpConnectionRegistrationRepository registrations;
  @Autowired
  OAuth2AuthorizationRequestResolver resolver;
  @Autowired
  InMemoryAuthorizationRequestRepository pending;
  @Autowired
  EnvService envService;
  @Autowired
  McpConnectionService connections;

  record Started(String id, OAuth2AuthorizationRequest request) {
  }

  /// A registered connection with a consent started the way `connectStart` will: resolved and saved.
  Started seedStarted() {
    var tenant = authAsAgent();
    var connection = mcpConnectionRepository.insert(
        McpConnection.createWithOAuth("linear", "linear", MCP_URL, new ObjectId()));
    var id = connection.id().toHexString();
    registrations.save(McpConnectionOAuthStoreTest.mkClientRegistration(id), MCP_URL);
    var request = resolver.resolve(new MockHttpServletRequest(), id);
    pending.saveAuthorizationRequest(request, new MockHttpServletRequest(), new MockHttpServletResponse());
    return new Started(id, request);
  }

  /// GET on the registered redirect URI as the provider sends the browser there: Spring's callback filter compares
  /// scheme, host, port and path against the registration, and MockMvc defaults the port to 80.
  static MockHttpServletRequestBuilder getCallback(String callback) throws MalformedURLException {
    var uri = URI.create(callback);
    var url = uri.toURL();
    var port = url.getPort() == -1 ? url.getDefaultPort() : url.getPort();
    return get(uri).with(request -> {
      request.setServerPort(port);
      return request;
    });
  }

  /// The SPA page the callback lands on.
  String mkLanding() {
    return "%s/connect/done".formatted(envService.getAppDomain());
  }

  /// The provider URL carries PKCE and `resource`; a denied consent on the registered callback is Spring's to
  /// match by `state` (consumed) and normalise onto the bare redirect URI, which lands in the SPA with the error.
  @Test
  void consentUrlIsCompleteAndDeniedConsentLandsWithError() throws Exception {
    var started = seedStarted();
    var id = started.id();
    var url = started.request().getAuthorizationRequestUri();
    var params = UriComponentsBuilder.fromUriString(url).build().getQueryParams();
    assertEquals("https://mcp.example/authorize", url.substring(0, url.indexOf('?')));
    assertEquals("S256", params.getFirst("code_challenge_method"));
    assertEquals(MCP_URL, URLDecoder.decode(params.getFirst("resource"), StandardCharsets.UTF_8));
    var callback = registrations.mkRedirectUri(id);
    assertEquals(callback, URLDecoder.decode(params.getFirst("redirect_uri"), StandardCharsets.UTF_8));

    var state = started.request().getState();
    mvc.perform(getCallback(callback).param("error", "access_denied").param("state", state))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("%s?error=access_denied".formatted(callback)));
    var byState = new MockHttpServletRequest();
    byState.setParameter(OAuth2ParameterNames.STATE, state);
    assertNull(pending.loadAuthorizationRequest(byState));

    mvc.perform(getCallback(callback).param("error", "access_denied"))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("%s?error=access_denied".formatted(mkLanding())));
  }

  /// A config client's consent carries its `authorize-params` and its fixed callback, where Spring's filter still
  /// finds the connection's pending request by `state`.
  @Test
  void configClientConsentHasItsParamsAndFixedCallback() throws Exception {
    authAsUser(mkTenant("org_test", "Test Org"), "admin@test.dev", "Admin");
    var connection = connections.connectWithOAuth("fake", "https://mcp.fake.test/mcp");
    var request = resolver.resolve(new MockHttpServletRequest(), connection.id().toHexString());
    pending.saveAuthorizationRequest(request, new MockHttpServletRequest(), new MockHttpServletResponse());

    var params = UriComponentsBuilder.fromUriString(request.getAuthorizationRequestUri()).build().getQueryParams();
    assertEquals("offline", params.getFirst("access_type"));
    var callback = registrations.mkRedirectUri("fake");
    assertEquals(callback, URLDecoder.decode(params.getFirst("redirect_uri"), StandardCharsets.UTF_8));

    mvc.perform(getCallback(callback).param("error", "access_denied").param("state", request.getState()))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl("%s?error=access_denied".formatted(callback)));
  }

  /// Spring's post-exchange redirect to the bare redirect URI lands in the SPA.
  @Test
  void bareCallbackLandsInTheSpa() throws Exception {
    var id = seedStarted().id();
    mvc.perform(get("/authorize/oauth2/code/%s".formatted(id)))
        .andExpect(status().isFound())
        .andExpect(redirectedUrl(mkLanding()));
  }

  /// The CIMD document the provider fetches names us and our callback.
  @Test
  void servesTheClientIdMetadataDocument() throws Exception {
    var id = new ObjectId().toHexString();
    mvc.perform(get("/%s/client-id-metadata.json".formatted(id)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.client_id", endsWith("/%s/client-id-metadata.json".formatted(id))))
        .andExpect(jsonPath("$.redirect_uris[0]", endsWith("/authorize/oauth2/code/%s".formatted(id))))
        .andExpect(jsonPath("$.client_name").value("Pump Up"))
        .andExpect(jsonPath("$.client_uri", not(emptyString())))
        .andExpect(jsonPath("$.token_endpoint_auth_method").value("none"));
  }

  /// Chain order: the new permit-all chain does not swallow the SPA surface.
  @Test
  void rpcStaysGated() throws Exception {
    mvc.perform(post("/rpc/mcpConnections.list").contentType("application/json").content("{}"))
        .andExpect(status().isUnauthorized());
  }
}
