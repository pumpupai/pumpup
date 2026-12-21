package pumpup.io.rpc;

import module java.base;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.integration.McpConnectionService;
import pumpup.core.integration.FakeMcpServer;
import pumpup.common.auth.Role;
import pumpup.domain.auth.User;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.oauth2client.InMemoryAuthorizationRequestRepository;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.McpConnectionDto.McpConnectStartInput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/// The `connections.*` procedures over a connection the service registered (fake server on localhost, which test
/// mode lets past the URL check): the consent URL with its parked `state`, the list row, the URL check.
/// `@RequiresRole` is the dispatcher's, proven in [HitlEndpointTest].
class McpConnectionsEndpointTest extends BaseIntegrationTest {

  @Autowired
  McpConnectionsEndpoint endpoint;
  @Autowired
  McpConnectionService service;
  @Autowired
  InMemoryAuthorizationRequestRepository pending;

  FakeMcpServer mcp;

  /// ADMIN of the seeded tenant, on a thread with a servlet request bound (the consent URL builder needs one).
  @BeforeEach
  void setUp() throws IOException {
    mcp = new FakeMcpServer();
    var tenant = mkTenant("org_test", "Test Org");
    var user = userRepository.save(User.create("user_admin", "admin@test.dev", "Admin"));
    var base = AuthUtils.getAuthFromUser(user, tenant);
    AuthUtils.setNewAuthFromEmpty(new PreAuthenticatedAuthenticationToken(base.getPrincipal(), null,
        List.of(new SimpleGrantedAuthority(Role.ADMIN.authority()))));
    RequestContextHolder.setRequestAttributes(
        new ServletRequestAttributes(new MockHttpServletRequest(), new MockHttpServletResponse()));
  }

  @AfterEach
  void tearDown() {
    RequestContextHolder.resetRequestAttributes();
    mcp.close();
  }

  /// A consent URL points at the provider and its `state` is parked for the callback; the list carries the
  /// connector's name.
  @Test
  void reconnectParksAConsentAndListShowsTheRow() {
    var connection = service.connectWithOAuth("linear", mcp.mcpUrl());

    var url = endpoint.reconnect(new IdWrapper(connection.id())).url();
    assertThat(url).startsWith(mcp.origin + "/authorize?");
    var state = UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
    var byState = new MockHttpServletRequest();
    byState.setParameter(OAuth2ParameterNames.STATE, URLDecoder.decode(state, StandardCharsets.UTF_8));
    assertNotNull(pending.loadAuthorizationRequest(byState));

    var row = endpoint.list(new Unit()).items().getFirst();
    assertEquals("linear", row.label());
    assertEquals(ConnectionStatus.PENDING, row.status());
    assertEquals("Admin", row.connectedByName());
  }

  /// A connect returns the new `PENDING` row's id with its consent URL, so the SPA can bind it to a project.
  @Test
  void connectStartReturnsTheNewConnection() {
    var started = endpoint.connectStart(new McpConnectStartInput("linear", mcp.mcpUrl()));

    assertThat(started.url()).startsWith(mcp.origin + "/authorize?");
    var row = endpoint.list(new Unit()).items().getFirst();
    assertEquals(row.id(), started.id());
    assertEquals(ConnectionStatus.PENDING, row.status());
  }

  /// The URL check sits at the boundary: a private address never reaches the service.
  @Test
  void privateUrlIsRejectedBeforeTheService() {
    var input = new McpConnectStartInput(null, "https://10.0.0.1/mcp");
    assertThrows(ValidationException.class, () -> endpoint.connectStart(input));
    assertTrue(endpoint.list(new Unit()).items().isEmpty());
  }
}
