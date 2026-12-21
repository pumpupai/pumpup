package pumpup.domain.integration;

import module java.base;
import lombok.With;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.bson.types.ObjectId;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.EncryptionAlgorithms;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.ExplicitEncrypted;
import org.springframework.data.mongodb.core.mapping.Unwrapped;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;

import pumpup.domain.common.PUDocMeta;
import pumpup.domain.common.PUDocument;
import pumpup.domain.integration.McpConnection.Auth.None;
import pumpup.domain.integration.McpConnection.Auth.OAuth;
import pumpup.domain.integration.McpConnection.Auth.Registering;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;

import static pumpup.common.Utils.toNonNull;
import static pumpup.common.Utils.mapIfNonNull;

/// An org-shared connection to a provider-hosted MCP server and how its requests authenticate (secrets under CSFLE).
/// Indexes: see _0001 migration.
///
/// @param id Mongo-assigned id; null at factory time. Doubles as the OAuth `registrationId` / principal name.
/// @param doc Tenant + audit meta, embedded flat via @Unwrapped.
/// @param label System-generated tool-prefix slug, case-insensitively unique within a tenant.
/// @param provider Registry key the URL came from; null for a custom URL.
/// @param mcpUrl The MCP server endpoint.
/// @param status `PENDING` until the first consent lands; `REAUTH_REQUIRED` once the grant dies.
/// @param connectedBy User who started the latest consent.
/// @param auth OAuth, a static header, or none.
@With
@Document
public record McpConnection(
    @Id ObjectId id,
    @Unwrapped.Nullable PUDocMeta doc,
    @NotNull @NotBlank String label,
    @Nullable String provider,
    @NotNull @NotBlank String mcpUrl,
    @NotNull ConnectionStatus status,
    @NotNull ObjectId connectedBy,
    @NotNull Auth auth) implements PUDocument {

  @Override
  public boolean equals(Object o) {
    return idEquals(o);
  }

  @Override
  public int hashCode() {
    return idHashCode();
  }

  @Override
  public String toString() {
    return idToString();
  }

  /// Fresh `PENDING` OAuth connection, [Registering] until discovery, which needs the id. `id`/audit null → Spring
  /// fills on insert.
  public static McpConnection createWithOAuth(String label, @Nullable String provider, String mcpUrl,
      ObjectId connectedBy) {
    // id null until first save (entity pattern)
    return new McpConnection(toNonNull(null), PUDocMeta.empty(), label, provider, mcpUrl,
        ConnectionStatus.PENDING, connectedBy, new Registering());
  }

  /// Fresh `ACTIVE` connection that sends `header` on every request; no consent to wait for.
  public static McpConnection createWithHeader(String label, @Nullable String provider,
      String mcpUrl, StaticHeader header, ObjectId connectedBy) {
    // id null until first save (entity pattern)
    return new McpConnection(toNonNull(null), PUDocMeta.empty(), label, provider, mcpUrl,
        ConnectionStatus.ACTIVE, connectedBy, header);
  }

  /// Fresh `ACTIVE` connection that sends no auth.
  public static McpConnection createWithoutAuth(String label, @Nullable String provider,
      String mcpUrl, ObjectId connectedBy) {
    // id null until first save (entity pattern)
    return new McpConnection(toNonNull(null), PUDocMeta.empty(), label, provider, mcpUrl,
        ConnectionStatus.ACTIVE, connectedBy, new None());
  }

  /// The registered OAuth auth; empty before registering and for a header or no-auth connection.
  public Optional<OAuth> findOAuth() {
    return auth instanceof OAuth oauth ? Optional.of(oauth) : Optional.empty();
  }

  /// [#findOAuth], for the grant flows, which only a registered OAuth connection reaches.
  public OAuth requireOAuth() {
    return findOAuth()
        .orElseThrow(() -> new IllegalStateException("MCP connection %s has no OAuth registration".formatted(id)));
  }

  /// Authorized: any other status needs an admin, and stops the runs of the projects that bind it.
  public boolean isActive() {
    return status == ConnectionStatus.ACTIVE;
  }

  /// [tmp slack] Slack, which agents use through the sandbox CLI until the Marketplace listing (pumpupai/monorepo#250).
  public boolean isSlack() {
    return "slack".equals(provider);
  }

  public enum ConnectionStatus {
    PENDING,
    ACTIVE,
    REAUTH_REQUIRED
  }

  /// How the connection's requests authenticate. Only OAuth waits `PENDING` for a consent.
  public sealed interface Auth {

    /// An OAuth connection, registered or not.
    default boolean isOAuth() {
      return switch (this) {
        case OAuth _,Registering _ -> true;
        case StaticHeader _,None _ -> false;
      };
    }

    /// An OAuth connection between insert and registering its client, which needs the id.
    record Registering() implements Auth {
    }

    /// The OAuth client made for the connection and the grant its tokens live in.
    ///
    /// @param registration From config, CIMD or DCR.
    /// @param grant Current token pair; null before consent and after a failed refresh.
    @With
    record OAuth(Registration registration, @Nullable Grant grant) implements Auth {
    }

    /// A static request header, such as `Authorization: Bearer <key>` or `X-Api-Key: <key>`; the value under CSFLE.
    record StaticHeader(
        @NotBlank String name,
        @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") @NotBlank String value)
        implements
          Auth {
    }

    /// No auth: the server is open, or its key is in the URL.
    record None() implements Auth {
    }
  }

  /// What refresh and reconnect read back from a [ClientRegistration], plus the MCP resource id the library
  /// keeps outside it. The grant type is always `authorization_code`; the redirect URI is rebuilt from the base URL.
  ///
  /// @param clientSecret From the config client or DCR (when the provider wants one); `""` for public clients (CIMD).
  /// @param resourceId The RFC 9728 protected-resource id (`resource` on authorize + token).
  /// @param clientKey The `McpClientsProps` client it came from; null for CIMD and DCR.
  public record Registration(
      String clientId,
      @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") String clientSecret,
      String clientAuthenticationMethod,
      List<String> scopes,
      String authorizationUri,
      String tokenUri,
      String resourceId,
      @Nullable String clientKey) {

    /// Snapshot of a registration as the library built it.
    public static Registration from(ClientRegistration reg, String resourceId, @Nullable String clientKey) {
      var provider = reg.getProviderDetails();
      // secret and authorization URI are non-null on a built authorization-code registration ("" when public)
      return new Registration(reg.getClientId(), Objects.requireNonNull(reg.getClientSecret()),
          reg.getClientAuthenticationMethod().getValue(), List.copyOf(reg.getScopes()),
          Objects.requireNonNull(provider.getAuthorizationUri()), provider.getTokenUri(), resourceId, clientKey);
    }

    /// Rebuilds the [ClientRegistration] under `registrationId` (the connection id hex).
    public ClientRegistration toClientRegistration(String registrationId, String redirectUri) {
      return ClientRegistration.withRegistrationId(registrationId)
          .clientId(clientId)
          .clientSecret(clientSecret)
          .clientAuthenticationMethod(new ClientAuthenticationMethod(clientAuthenticationMethod))
          .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
          .redirectUri(redirectUri)
          .scope(scopes)
          .authorizationUri(authorizationUri)
          .tokenUri(tokenUri)
          .build();
    }
  }

  /// The token pair of one [OAuth2AuthorizedClient] — values under CSFLE, never queried. `accessExpiresAt`
  /// is what the refresh provider checks; null when the provider reported none.
  public record Grant(
      @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") String accessToken,
      @Nullable Instant accessExpiresAt,
      @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") @Nullable String refreshToken) {

    /// Snapshot of a client's tokens as Spring Security holds them.
    public static Grant from(OAuth2AuthorizedClient client) {
      var access = client.getAccessToken();
      var refresh = mapIfNonNull(client.getRefreshToken(), OAuth2RefreshToken::getTokenValue);
      return new Grant(access.getTokenValue(), access.getExpiresAt(), refresh);
    }

    /// Rebuilds the [OAuth2AuthorizedClient]; the token type is always bearer.
    public OAuth2AuthorizedClient toAuthorizedClient(ClientRegistration registration, String principalName) {
      var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, accessToken, null, accessExpiresAt);
      var refresh = mapIfNonNull(refreshToken, v -> new OAuth2RefreshToken(v, null));
      return new OAuth2AuthorizedClient(registration, principalName, access, refresh);
    }
  }
}
