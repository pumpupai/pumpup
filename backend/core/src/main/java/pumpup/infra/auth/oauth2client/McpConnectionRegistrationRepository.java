package pumpup.infra.auth.oauth2client;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springaicommunity.mcp.security.client.sync.oauth2.registration.McpClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.stereotype.Component;

import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.Auth.OAuth;
import pumpup.domain.integration.McpConnection.Registration;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.thirdparty.McpClientsProps;

/// [McpClientRegistrationRepository] over the connection document: `registrationId` = connection id hex. The
/// redirect URI is rebuilt from the public origin on every read, so a registration is bound to one environment.
@Component
@RequiredArgsConstructor
public class McpConnectionRegistrationRepository implements McpClientRegistrationRepository {

  private final McpConnectionRepository mcpConnections;
  private final EnvService envService;
  private final McpClientsProps mcpClients;

  /// Spring's callback URI: `{origin}/authorize/oauth2/code/{key}`, using the Control Plane relay origin for
  /// pre-registered config clients in Cloud.
  public String mkRedirectUri(String key) {
    var baseUrl = envService.isCloudEnv() && mcpClients.clients().containsKey(key)
        ? EnvService.OAUTH_RELAY_BASE_URL
        : envService.getServerDomain();
    return "%s/authorize/oauth2/code/%s".formatted(baseUrl, key);
  }

  /// The [ClientRegistration] of connection `id`'s OAuth registration.
  public ClientRegistration toClientRegistration(ObjectId id, Registration registration) {
    var registrationId = id.toHexString();
    // a config client's provider allows one exact redirect URI; Spring's grant filter finds the connection by `state`
    var redirectKey = Objects.requireNonNullElse(registration.clientKey(), registrationId);
    return registration.toClientRegistration(registrationId, mkRedirectUri(redirectKey));
  }

  @Override
  public @Nullable ClientRegistration findByRegistrationId(String registrationId) {
    // the CIMD / DCR managers' existence check lands here while the row is still pre-discovery
    var id = new ObjectId(registrationId);
    return findRegistration(id).map(r -> toClientRegistration(id, r)).orElse(null);
  }

  /// The registration of an OAuth connection; empty before registering, and for a header or no-auth connection.
  private Optional<Registration> findRegistration(ObjectId id) {
    return mcpConnections.findById(id).flatMap(McpConnection::findOAuth).map(OAuth::registration);
  }

  /// Deprecated upstream and no longer called by the library; the interface still declares it.
  @Override
  @SuppressWarnings("deprecation")
  public void addClientRegistration(ClientRegistration clientRegistration, @Nullable String resourceId) {
    save(clientRegistration, resourceId);
  }

  @Override
  public void save(ClientRegistration clientRegistration, @Nullable String resourceId) {
    // both managers pass the discovered resource id; without one the `resource` parameter can't be sent
    var registration = Registration.from(clientRegistration, Objects.requireNonNull(resourceId), null);
    // a re-registration keeps the grant
    mcpConnections.updateById(new ObjectId(clientRegistration.getRegistrationId()), c -> {
      var oauth = c.findOAuth().map(o -> o.withRegistration(registration)).orElse(new OAuth(registration, null));
      return c.withAuth(oauth);
    });
  }

  @Override
  public void updateClientRegistration(String registrationId, Consumer<ClientRegistration.Builder> consumer) {
    // scope step-up: rebuild through Spring's builder so the consumer sees the full registration
    mcpConnections.updateById(new ObjectId(registrationId), c -> {
      var oauth = c.requireOAuth();
      var registration = oauth.registration();
      var builder = ClientRegistration.withClientRegistration(toClientRegistration(c.id(), registration));
      consumer.accept(builder);
      var updated = Registration.from(builder.build(), registration.resourceId(), registration.clientKey());
      return c.withAuth(oauth.withRegistration(updated));
    });
  }

  @Override
  public @Nullable String findResourceIdByRegistrationId(String registrationId) {
    var id = new ObjectId(registrationId);
    return findRegistration(id).map(Registration::resourceId).orElse(null);
  }
}
