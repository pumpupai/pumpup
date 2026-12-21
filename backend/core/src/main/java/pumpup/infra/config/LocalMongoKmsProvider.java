package pumpup.infra.config;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.BsonDocument;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

import pumpup.infra.config.thirdparty.MongoKmsProps;

/// Local 96-byte master-key KMS provider for Mongo CSFLE (`kms-provider: local`).
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.third-party.mongo.kms-provider", havingValue = "local", matchIfMissing = true)
public class LocalMongoKmsProvider implements MongoKmsProvider {

  private final MongoKmsProps kmsProps;

  @Override
  public String providerName() {
    return "local";
  }

  @Override
  public Map<String, Map<String, Object>> mkKmsProviders() {
    // NOTE - using decoded as per code samples...conflicting info in docs
    var localEncryptionKey = Base64.getDecoder().decode(kmsProps.localEncryptionKey());
    Assert.isTrue(localEncryptionKey.length == 96,
        "Invalid encryption key length %d".formatted(localEncryptionKey.length));
    return Map.of("local", Map.of("key", localEncryptionKey));
  }

  @Override
  public Optional<BsonDocument> mkMasterKey() {
    return Optional.empty();
  }
}
