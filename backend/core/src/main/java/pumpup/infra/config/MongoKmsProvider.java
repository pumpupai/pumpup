package pumpup.infra.config;

import module java.base;

import org.bson.BsonDocument;

/// Supplies Mongo CSFLE KMS provider credentials and master-key metadata (a local key, or a KMS a build adds).
public interface MongoKmsProvider {

  /// Mongo driver KMS provider name (e.g. `"local"`).
  String providerName();

  /// Provider map passed to Mongo `AutoEncryptionSettings` / `ClientEncryptionSettings`.
  Map<String, Map<String, Object>> mkKmsProviders();

  /// Master key document passed to `DataKeyOptions.masterKey` when creating DEKs; empty for `local`.
  Optional<BsonDocument> mkMasterKey();
}
