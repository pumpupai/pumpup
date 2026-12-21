package pumpup.infra.config;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.BsonDocument;
import org.bson.BsonString;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/// Cloud KMS provider for Mongo CSFLE (`kms-provider: gcp`), using ADC and the project's `pu-key-ring`.
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.third-party.mongo.kms-provider", havingValue = "gcp")
public class GcpMongoKmsProvider implements MongoKmsProvider {

  private final GCPConfig.GCPInfo gcpInfo;

  @Override
  public String providerName() {
    return "gcp";
  }

  @Override
  public Map<String, Map<String, Object>> mkKmsProviders() {
    // pull from ADC
    return Map.of("gcp", Map.of());
  }

  @Override
  public Optional<BsonDocument> mkMasterKey() {
    var masterKey = new BsonDocument();
    masterKey.put("projectId", new BsonString(gcpInfo.projectId()));
    masterKey.put("location", new BsonString("us-central1"));
    masterKey.put("keyRing", new BsonString("pu-key-ring"));
    masterKey.put("keyName", new BsonString("mongodb-master-key"));
    return Optional.of(masterKey);
  }
}
