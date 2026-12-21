package pumpup.domain.integration;

import module java.base;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.BsonBinarySubType;
import org.bson.Document;
import org.bson.types.Binary;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;

import pumpup.BaseIntegrationTest;
import pumpup.domain.integration.McpConnection.Grant;
import pumpup.domain.integration.McpConnection.Registration;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnection.Auth.OAuth;
import pumpup.domain.integration.McpConnection.Auth.StaticHeader;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo): the secrets are ciphertext at rest (CSFLE) and survive the `_0011` move, and reads
/// are tenant-scoped.
class McpConnectionCrudTest extends BaseIntegrationTest {

  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  MongoTemplate mongoTemplate;
  @Value("${spring.mongodb.uri}")
  String mongoUri;

  static final Instant EXPIRES = Instant.parse("2024-01-15T11:00:00Z");
  static final String REDIRECT = "https://app.example/authorize/oauth2/code/x";

  /// A public client with a (test-only) secret so the encrypted field is exercised.
  static ClientRegistration mkClientRegistration(String id) {
    return ClientRegistration.withRegistrationId(id)
        .clientId("https://app.example/%s/client-id-metadata.json".formatted(id))
        .clientSecret("s3cret")
        .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri(REDIRECT)
        .scope("read", "write")
        .authorizationUri("https://mcp.example/authorize")
        .tokenUri("https://mcp.example/token")
        .build();
  }

  /// A bearer access token with expiry plus a refresh token.
  static OAuth2AuthorizedClient mkAuthorizedClient(ClientRegistration reg, String principal) {
    var access = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access-1", null, EXPIRES);
    return new OAuth2AuthorizedClient(reg, principal, access, new OAuth2RefreshToken("refresh-1", null));
  }

  /// Insert an `ACTIVE` connection with registration and grant.
  McpConnection seedConnection(String label) {
    var clientReg = mkClientRegistration("seed");
    var reg = Registration.from(clientReg, "https://mcp.example/mcp", null);
    var grant = Grant.from(mkAuthorizedClient(clientReg, "seed"));
    var connection = McpConnection.createWithOAuth(label, "linear", "https://mcp.example/mcp", new ObjectId())
        .withAuth(new OAuth(reg, grant)).withStatus(ConnectionStatus.ACTIVE);
    return mcpConnectionRepository.insert(connection);
  }

  /// Plaintext through the mapped read; BSON `Binary` subtype 6 through a client with no auto-decryption.
  @Test
  void tokensAreCiphertextAtRest() {
    authAsAgent();
    var saved = seedConnection("linear");

    var loaded = mcpConnectionRepository.findByIdThrow(saved.id()).requireOAuth();
    assertEquals("access-1", loaded.grant().accessToken());
    assertEquals("refresh-1", loaded.grant().refreshToken());
    assertEquals("s3cret", loaded.registration().clientSecret());

    try (var plain = MongoClients.create(mongoUri)) {
      var raw = findRawAuth(plain, saved.id());
      var grant = raw.get("grant", Document.class);
      var registration = raw.get("registration", Document.class);
      assertEncrypted(grant.get("accessToken"));
      assertEncrypted(grant.get("refreshToken"));
      assertEncrypted(registration.get("clientSecret"));
      // the non-secret neighbours stay queryable plaintext
      assertEquals("https://mcp.example/token", registration.getString("tokenUri"));
    }
  }

  /// A header connection's key: plaintext through the mapped read, ciphertext at rest; the header name stays plain.
  @Test
  void headerValueIsCiphertextAtRest() {
    authAsAgent();
    var header = new StaticHeader("X-Api-Key", "key-1");
    var connection = McpConnection.createWithHeader("heyreach", null, "https://mcp.example/mcp", header,
        new ObjectId());
    var saved = mcpConnectionRepository.insert(connection);

    assertEquals(header, mcpConnectionRepository.findByIdThrow(saved.id()).auth());
    try (var plain = MongoClients.create(mongoUri)) {
      var raw = findRawAuth(plain, saved.id());
      assertEncrypted(raw.get("value"));
      assertEquals("X-Api-Key", raw.getString("name"));
    }
  }

  /// The stored `auth` of connection `id`, read by a client with no auto-decryption.
  Document findRawAuth(MongoClient plain, ObjectId id) {
    var raw = plain.getDatabase(mongoTemplate.getDb().getName())
        .getCollection(mongoTemplate.getCollectionName(McpConnection.class))
        .find(new Document("_id", id)).first();
    assertNotNull(raw);
    return raw.get("auth", Document.class);
  }

  /// BSON binary subtype 6 = CSFLE ciphertext.
  static void assertEncrypted(Object value) {
    assertInstanceOf(Binary.class, value);
    assertEquals(BsonBinarySubType.ENCRYPTED.getValue(), ((Binary) value).getType());
  }
}
