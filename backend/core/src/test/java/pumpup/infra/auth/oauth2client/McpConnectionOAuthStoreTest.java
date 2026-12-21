package pumpup.infra.auth.oauth2client;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import pumpup.BaseIntegrationTest;
import pumpup.domain.auth.Tenant;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.external.AppEvents.McpConnectionActivated;
import pumpup.external.AppEvents.McpConnectionReauthRequired;
import pumpup.infra.auth.AuthUtils;

import static org.junit.jupiter.api.Assertions.*;

/// The Spring Security / `mcp-client-security` stores over the connection document: registrations and grants
/// round-trip, the authorized-client manager serves a stored grant off any thread with no servlet request, and a
/// status change publishes its event once.
@RecordApplicationEvents
class McpConnectionOAuthStoreTest extends BaseIntegrationTest {

  static final String MCP_URL = "https://mcp.example/mcp";

  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  McpConnectionRegistrationRepository registrations;
  @Autowired
  McpConnectionAuthorizedClientService authorizedClients;
  @Autowired
  OAuth2AuthorizedClientManager clientManager;
  @Autowired
  ApplicationEvents applicationEvents;

  /// A public (CIMD-shaped) registration, as the library would build it.
  static ClientRegistration mkClientRegistration(String id) {
    return ClientRegistration.withRegistrationId(id)
        .clientId("https://api.example/%s/client-id-metadata.json".formatted(id))
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("https://api.example/authorize/oauth2/code/%s".formatted(id))
        .scope("read", "write")
        .authorizationUri("https://mcp.example/authorize")
        .tokenUri("https://mcp.example/token")
        .build();
  }

  /// A fresh `PENDING` row, registered through the library-facing repository; returns its id hex.
  String seedRegistered(Tenant tenant) {
    var connection = mcpConnectionRepository.insert(
        McpConnection.createWithOAuth("linear", "linear", MCP_URL, new ObjectId()));
    var id = connection.id().toHexString();
    registrations.save(mkClientRegistration(id), MCP_URL);
    return id;
  }

  /// Pre-discovery reads as absent; after `add` the registration, resource id and a scope step-up all persist.
  @Test
  void registrationRoundTrips() {
    var tenant = authAsAgent();
    var pending = mcpConnectionRepository.insert(
        McpConnection.createWithOAuth("linear", "linear", MCP_URL, new ObjectId()));
    var id = pending.id().toHexString();
    assertNull(registrations.findByRegistrationId(id));

    registrations.save(mkClientRegistration(id), MCP_URL);
    var found = registrations.findByRegistrationId(id);
    assertEquals(id, found.getRegistrationId());
    assertEquals("https://api.example/%s/client-id-metadata.json".formatted(id), found.getClientId());
    assertEquals(Set.of("read", "write"), found.getScopes());
    assertTrue(found.getRedirectUri().endsWith("/authorize/oauth2/code/%s".formatted(id)));
    assertEquals(MCP_URL, registrations.findResourceIdByRegistrationId(id));

    registrations.updateClientRegistration(id, b -> b.scope("read", "write", "admin"));
    assertEquals(Set.of("read", "write", "admin"), registrations.findByRegistrationId(id).getScopes());
    assertEquals(MCP_URL, registrations.findResourceIdByRegistrationId(id));
  }

  /// A saved grant flips the row `ACTIVE`, loads back, and feeds the manager on a virtual thread under the org
  /// system token; removing it flips `REAUTH_REQUIRED` and reads as unauthorized.
  @Test
  void grantSavesLoadsAndFeedsTheManagerOffRequest() {
    var tenant = authAsAgent();
    var id = seedRegistered(tenant);
    var registration = registrations.findByRegistrationId(id);
    var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-1", null,
        Instant.now().plusSeconds(3600));
    var client = new OAuth2AuthorizedClient(registration, id, access, new OAuth2RefreshToken("refresh-1", null));
    assertNull(authorizedClients.loadAuthorizedClient(id, id));

    authorizedClients.saveAuthorizedClient(client, AuthUtils.getOrgSystemToken(tenant));
    assertEquals(ConnectionStatus.ACTIVE, mcpConnectionRepository.findByIdThrow(new ObjectId(id)).status());
    OAuth2AuthorizedClient loaded = authorizedClients.loadAuthorizedClient(id, id);
    assertEquals("access-1", loaded.getAccessToken().getTokenValue());
    assertEquals("refresh-1", loaded.getRefreshToken().getTokenValue());
    assertEquals(id, loaded.getPrincipalName());

    var authorized = assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
        return executor.submit(() -> {
          AuthUtils.setNewAuthFromEmpty(AuthUtils.getOrgSystemToken(tenant));
          return clientManager.authorize(OAuth2AuthorizeRequest.withClientRegistrationId(id).principal(id).build());
        }).get();
      }
    });
    assertEquals("access-1", authorized.getAccessToken().getTokenValue());

    authorizedClients.removeAuthorizedClient(id, id);
    var removed = mcpConnectionRepository.findByIdThrow(new ObjectId(id));
    assertEquals(ConnectionStatus.REAUTH_REQUIRED, removed.status());
    assertNull(removed.requireOAuth().grant());
    assertNull(authorizedClients.loadAuthorizedClient(id, id));
  }

  /// Consent and reconnect each publish one activation and the first loss one reauth event; a refresh's save, and a
  /// second mark of the same loss, publish nothing.
  @Test
  void aStatusChangePublishesItsEventOnce() {
    var tenant = authAsAgent();
    var id = seedRegistered(tenant);
    var registration = registrations.findByRegistrationId(id);
    var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-1", null,
        Instant.now().plusSeconds(3600));
    var client = new OAuth2AuthorizedClient(registration, id, access, new OAuth2RefreshToken("refresh-1", null));
    var system = AuthUtils.getOrgSystemToken(tenant);

    authorizedClients.saveAuthorizedClient(client, system);
    authorizedClients.saveAuthorizedClient(client, system);
    authorizedClients.removeAuthorizedClient(id, id);
    authorizedClients.markReauthRequired(new ObjectId(id));
    authorizedClients.saveAuthorizedClient(client, system);

    assertEquals(2, applicationEvents.stream(McpConnectionActivated.class).count());
    assertEquals(1, applicationEvents.stream(McpConnectionReauthRequired.class).count());
  }
}
