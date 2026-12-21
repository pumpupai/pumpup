package pumpup.infra.auth.oauth2client;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.stereotype.Component;

import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnection.Grant;
import pumpup.domain.integration.McpConnection.Registration;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.external.AppEvents.McpConnectionActivated;
import pumpup.external.AppEvents.McpConnectionReauthRequired;

/// The connection's grant as Spring Security's authorized client, keyed by registration id (= connection id) with
/// the principal ignored: one client per connection. The request-scoped view exists because the consent callback
/// is anonymous, which Spring's default would park in the session; the status follows the grant, and this class
/// is its only writer.
@Component
@RequiredArgsConstructor
public class McpConnectionAuthorizedClientService
    implements OAuth2AuthorizedClientService, OAuth2AuthorizedClientRepository {

  private final McpConnectionRepository mcpConnections;
  private final McpConnectionRegistrationRepository registrations;
  private final ApplicationEventPublisher events;

  @Override
  @SuppressWarnings("unchecked")
  public <T extends OAuth2AuthorizedClient> @Nullable T loadAuthorizedClient(String clientRegistrationId,
      String principalName) {
    // no grant (pre-consent, or removed after a failed refresh) reads as "not authorized"
    return (T) mcpConnections.findById(new ObjectId(clientRegistrationId))
        .flatMap(c -> c.findOAuth().flatMap(o -> Optional.ofNullable(o.grant())
            .map(g -> toAuthorizedClient(c.id(), o.registration(), g))))
        .orElse(null);
  }

  /// The [OAuth2AuthorizedClient] of connection `id`'s grant, under its own registration.
  private OAuth2AuthorizedClient toAuthorizedClient(ObjectId id, Registration registration, Grant grant) {
    var clientRegistration = registrations.toClientRegistration(id, registration);
    return grant.toAuthorizedClient(clientRegistration, id.toHexString());
  }

  @Override
  public void saveAuthorizedClient(OAuth2AuthorizedClient authorizedClient, Authentication principal) {
    // consent and refresh both land here; a refresh rotates the refresh token, so the write completes before use
    var grant = Grant.from(authorizedClient);
    var id = new ObjectId(authorizedClient.getClientRegistration().getRegistrationId());
    updateConnection(id, c -> c.withAuth(c.requireOAuth().withGrant(grant)).withStatus(ConnectionStatus.ACTIVE));
  }

  @Override
  public void removeAuthorizedClient(String clientRegistrationId, String principalName) {
    // the manager's failure handler: `invalid_grant` on refresh → the user has to reconnect
    var id = new ObjectId(clientRegistrationId);
    updateConnection(id,
        c -> c.withAuth(c.requireOAuth().withGrant(null)).withStatus(ConnectionStatus.REAUTH_REQUIRED));
  }

  /// Flip the MCP connection to `REAUTH_REQUIRED`, keeping its grant: the MCP server refused it. Runs of the projects
  /// that bind it stop until an admin reconnects.
  public McpConnection markReauthRequired(ObjectId id) {
    return updateConnection(id, c -> c.withStatus(ConnectionStatus.REAUTH_REQUIRED));
  }

  /// Give a header connection a new header and make it `ACTIVE`, with `connectedBy` as the admin who did it. Runs of
  /// the projects that bind it resume.
  public McpConnection replaceHeader(ObjectId id, StaticHeader header, ObjectId connectedBy) {
    return updateConnection(id,
        c -> c.withAuth(header).withStatus(ConnectionStatus.ACTIVE).withConnectedBy(connectedBy));
  }

  /// [McpConnectionRepository#updateById], publishing the status event when `change` changes the status. One at a
  /// time, so concurrent writers publish a change once.
  private synchronized McpConnection updateConnection(ObjectId id, UnaryOperator<McpConnection> change) {
    var before = mcpConnections.findByIdThrow(id);
    var after = mcpConnections.save(change.apply(before));
    // every refresh saves ACTIVE again, and a failing turn can mark the same connection more than once
    if (before.status() != after.status())
      events.publishEvent(switch (after.status()) {
        case ACTIVE -> new McpConnectionActivated(after);
        case REAUTH_REQUIRED -> new McpConnectionReauthRequired(after);
        case PENDING -> throw new IllegalStateException("nothing writes PENDING");
      });
    return after;
  }

  /* OAuth2AuthorizedClientRepository — the on-request view, same store */

  @Override
  public <T extends OAuth2AuthorizedClient> @Nullable T loadAuthorizedClient(String clientRegistrationId,
      Authentication principal, HttpServletRequest request) {
    return loadAuthorizedClient(clientRegistrationId, clientRegistrationId);
  }

  @Override
  public void saveAuthorizedClient(OAuth2AuthorizedClient authorizedClient, Authentication principal,
      HttpServletRequest request, HttpServletResponse response) {
    saveAuthorizedClient(authorizedClient, principal);
  }

  @Override
  public void removeAuthorizedClient(String clientRegistrationId, Authentication principal,
      HttpServletRequest request, HttpServletResponse response) {
    removeAuthorizedClient(clientRegistrationId, clientRegistrationId);
  }
}
