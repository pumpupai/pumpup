package pumpup.core.integration;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.domain.project.Project;
import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnection.Auth.None;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.oauth2client.McpConnectionRegistrationRepository;
import pumpup.infra.config.components.EnvService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;

/// The connect flow against a fake MCP server on localhost: CIMD and DCR registration, registration from a config
/// client, label suffixing, the two rejections (no challenge, nothing discoverable) leaving no row, header and no-auth
/// connections, reconnect and disconnect, which is refused while a project is bound.
class McpConnectionServiceTest extends BaseIntegrationTest {

  @Autowired
  McpConnectionService service;
  @Autowired
  McpConnectionRepository mcpConnections;
  @Autowired
  McpConnectionRegistrationRepository registrations;
  @Autowired
  EnvService envService;
  @Autowired
  ProjectService projectService;
  @Autowired
  ProjectRepository projectRepository;

  FakeMcpServer mcp;
  Tenant tenant;
  User user;

  @BeforeEach
  void setUp() throws IOException {
    mcp = new FakeMcpServer();
    tenant = mkTenant("org_test", "Test Org");
    user = authAsUser(tenant, "admin@test.dev", "Admin");
  }

  @AfterEach
  void tearDown() {
    mcp.close();
  }

  /// A CIMD-capable server: the registration is derived from discovery (our document URL as client id, scopes
  /// from the challenge, the URL as resource id) with no provider call; a second connect gets the suffixed label.
  @Test
  void connectRegistersWithCimdAndSuffixesTheLabel() {
    var first = service.connectWithOAuth("linear", mcp.mcpUrl());

    assertEquals(ConnectionStatus.PENDING, first.status());
    assertEquals("linear", first.label());
    assertEquals(user.id(), first.connectedBy());
    var registration = first.requireOAuth().registration();
    var clientId = "%s/%s/client-id-metadata.json".formatted(envService.getServerDomain(), first.id());
    assertEquals(clientId, registration.clientId());
    assertEquals(List.of("read"), registration.scopes());
    assertEquals(mcp.mcpUrl(), registration.resourceId());
    assertEquals(mcp.origin + "/authorize", registration.authorizationUri());
    assertTrue(mcp.registrations.isEmpty());

    assertEquals("linear_2", service.connectWithOAuth("linear", mcp.mcpUrl()).label());
  }

  /// A URL a config client serves (test profile `app.mcp.clients.fake`) registers from config: no probe or
  /// discovery (its host doesn't resolve), a confidential client, and the client's fixed callback.
  @Test
  void configuredUrlRegistersFromConfig() {
    var url = "https://mcp.fake.test/mcp";
    var connection = service.connectWithOAuth("fake", url);

    var registration = connection.requireOAuth().registration();
    assertEquals("fake", registration.clientKey());
    assertEquals("fake-client", registration.clientId());
    assertEquals(List.of("fake.read"), registration.scopes());
    assertEquals("client_secret_basic", registration.clientAuthenticationMethod());
    assertEquals(url, registration.resourceId());
    var redirectUri = registrations.toClientRegistration(connection.id(), registration).getRedirectUri();
    assertThat(redirectUri).endsWith("/authorize/oauth2/code/fake");
  }

  /// Without CIMD support the client is registered dynamically: a public client with refresh and the challenge's
  /// scope under our callback, and the issued client id is what gets stored.
  @Test
  void connectFallsBackToDcr() {
    mcp.cimd = false;
    var connection = service.connectWithOAuth("monday", mcp.mcpUrl());

    assertEquals("dcr-client", connection.requireOAuth().registration().clientId());
    assertThat(mcp.registrations).hasSize(1);
    var body = FakeMcpServer.JSON.readTree(mcp.registrations.getFirst());
    assertEquals("[\"authorization_code\",\"refresh_token\"]", body.get("grant_types").toString());
    assertEquals("none", body.path("token_endpoint_auth_method").asString());
    assertEquals("read", body.path("scope").asString());
    assertEquals(registrations.mkRedirectUri(connection.id().toHexString()),
        body.path("redirect_uris").get(0).asString());
  }

  /// A server that answers without a bearer challenge is not an OAuth MCP server; nothing is left behind.
  @Test
  void serverWithoutAChallengeIsRejected() {
    var e = assertThrows(ValidationException.class, () -> service.connectWithOAuth("open", mcp.origin + "/open"));

    assertThat(e.getMessage()).contains("HTTP 200");
    assertTrue(mcpConnections.findAll().isEmpty());
  }

  /// A challenge with nothing discoverable behind it: the row does not survive the failed registration.
  @Test
  void undiscoverableServerLeavesNoRow() {
    mcp.publishMetadata = false;
    var e = assertThrows(ValidationException.class, () -> service.connectWithOAuth("atlassian", mcp.mcpUrl()));

    assertThat(e.getMessage()).contains(mcp.mcpUrl());
    assertTrue(mcpConnections.findAll().isEmpty());
  }

  /// The key the server accepts gives an `ACTIVE` connection that stores it, with no OAuth registration.
  @Test
  void headerConnectStoresTheKey() {
    var header = new StaticHeader("Authorization", "Bearer %s".formatted(mcp.token));
    var connection = service.connectWithHeader("heyreach", mcp.mcpUrl(), header);

    assertEquals(ConnectionStatus.ACTIVE, connection.status());
    assertEquals("heyreach", connection.label());
    assertEquals(header, mcpConnections.findByIdThrow(connection.id()).auth());
  }

  /// A key the server refuses is reported with its status, and nothing is left behind.
  @Test
  void refusedKeyLeavesNoRow() {
    var header = new StaticHeader("Authorization", "Bearer wrong");
    var e = assertThrows(ValidationException.class, () -> service.connectWithHeader("heyreach", mcp.mcpUrl(), header));

    assertThat(e.getMessage()).contains("HTTP 401");
    assertTrue(mcpConnections.findAll().isEmpty());
  }

  /// A server without auth connects with no header.
  @Test
  void openServerConnectsWithNoHeader() {
    var connection = service.connectWithoutAuth("open", mcp.origin + "/open");

    assertEquals(ConnectionStatus.ACTIVE, connection.status());
    assertInstanceOf(None.class, connection.auth());
  }

  /// A new key brings a `REAUTH_REQUIRED` header connection back to `ACTIVE`; an OAuth or no-auth connection has no
  /// header to replace.
  @Test
  void replaceHeaderRestoresAHeaderConnectionOnly() {
    var connection = service.connectWithHeader("heyreach", mcp.mcpUrl(),
        new StaticHeader("Authorization", "Bearer %s".formatted(mcp.token)));
    mcpConnections.updateById(connection.id(), c -> c.withStatus(ConnectionStatus.REAUTH_REQUIRED));
    mcp.token = "access-2";

    var header = new StaticHeader("Authorization", "Bearer access-2");
    var replaced = service.replaceHeader(connection.id(), header);

    assertEquals(ConnectionStatus.ACTIVE, replaced.status());
    assertEquals(header, replaced.auth());
    var oauth = service.connectWithOAuth("linear", mcp.mcpUrl());
    assertThrows(ValidationException.class, () -> service.replaceHeader(oauth.id(), header));
    var open = service.connectWithoutAuth("open", mcp.origin + "/open");
    assertThrows(ValidationException.class, () -> service.replaceHeader(open.id(), header));
  }

  /// Reconnect keeps the registration and takes the caller as `connectedBy`; disconnect removes the row.
  @Test
  void reconnectTakesTheCallerAndDisconnectDeletes() {
    var connection = service.connectWithOAuth("linear", mcp.mcpUrl());
    // `authAsUser` mints one fixed external id, so the second user is built by hand
    var other = userRepository.save(User.create("user_ops", "ops@test.dev", "Ops"));
    AuthUtils.setNewAuthFromEmpty(AuthUtils.getAuthFromUser(other, tenant));

    var reconnected = service.reconnect(connection.id());
    assertEquals(other.id(), reconnected.connectedBy());
    assertEquals(connection.auth(), reconnected.auth());

    service.disconnect(connection.id());
    assertTrue(mcpConnections.findById(connection.id()).isEmpty());
  }

  /// A project bound to the connection refuses the disconnect, by name, and nothing changes; after the project
  /// unbinds it the disconnect deletes, and the other project's other binding stays.
  @Test
  void disconnectIsRefusedWhileAProjectIsBound() {
    var linear = service.connectWithOAuth("linear", mcp.mcpUrl());
    var notion = service.connectWithOAuth("notion", mcp.mcpUrl());
    var claims = projectService.createProject("Claims", Project.DEFAULT_ICON, "", new Document(), List.of());
    var refunds = projectService.createProject("Refunds", Project.DEFAULT_ICON, "", new Document(), List.of());
    projectService.updateMcpConnections(claims.id(), _ -> Set.of(linear.id()));
    projectService.updateMcpConnections(refunds.id(), _ -> Set.of(notion.id()));

    var e = assertThrows(ConflictException.class, () -> service.disconnect(linear.id()));

    assertThat(e.getMessage()).contains("Claims").doesNotContain("Refunds");
    assertTrue(mcpConnections.findById(linear.id()).isPresent());

    projectService.updateMcpConnections(claims.id(), _ -> Set.of());
    service.disconnect(linear.id());

    assertTrue(mcpConnections.findById(linear.id()).isEmpty());
    assertEquals(Set.of(notion.id()), projectRepository.findByIdThrow(refunds.id()).mcpConnections());
  }
}
