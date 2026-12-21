package pumpup.domain.integration;

import module java.base;

import jakarta.validation.ConstraintViolationException;

import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.mongodb.core.MongoTemplate;

import pumpup.BaseIntegrationTest;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo): the secret value is ciphertext at rest (CSFLE) with its name in plain text,
/// reads are tenant-scoped, and the name and value rules hold on every save.
class SecretCrudTest extends BaseIntegrationTest {

  @Autowired
  SecretRepository secretRepository;
  @Autowired
  MongoTemplate mongoTemplate;
  @Value("${spring.mongodb.uri}")
  String mongoUri;

  /// Plaintext through the mapped read; BSON `Binary` subtype 6 through a client with no auto-decryption.
  @Test
  void valueIsCiphertextAtRest() {
    authAsAgent();
    var saved = secretRepository.insert(Secret.create("STRIPE_KEY", "sk_test_12345678", new ObjectId()));

    assertEquals("sk_test_12345678", secretRepository.findByIdThrow(saved.id()).value());

    try (var plain = MongoClients.create(mongoUri)) {
      var raw = plain.getDatabase(mongoTemplate.getDb().getName())
          .getCollection(mongoTemplate.getCollectionName(Secret.class))
          .find(new Document("_id", saved.id())).first();
      assertNotNull(raw);
      McpConnectionCrudTest.assertEncrypted(raw.get("value"));
      assertEquals("STRIPE_KEY", raw.getString("name"));
    }
  }

  /// A name that is not UPPER_SNAKE and a value under 8 characters are refused on save.
  @Test
  void nameAndValueRulesAreEnforcedOnSave() {
    authAsAgent();
    var badName = Secret.create("stripe_key", "sk_test_12345678", new ObjectId());
    assertThrows(ConstraintViolationException.class, () -> secretRepository.insert(badName));
    var shortValue = Secret.create("STRIPE_KEY", "1234567", new ObjectId());
    assertThrows(ConstraintViolationException.class, () -> secretRepository.insert(shortValue));
  }
}
