package pumpup.infra.config;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import com.mongodb.AutoEncryptionSettings;
import com.mongodb.ClientEncryptionSettings;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.model.vault.DataKeyOptions;
import com.mongodb.client.vault.ClientEncryption;
import com.mongodb.client.vault.ClientEncryptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.convert.encryption.MongoEncryptionConverter;
import org.springframework.data.mongodb.core.encryption.EncryptionKey;
import org.springframework.data.mongodb.core.encryption.EncryptionKeyResolver;
import org.springframework.data.mongodb.core.encryption.MongoClientEncryption;

/// Mongo CSFLE: the KMS providers, the key vault handle with its DEKs, and the `@Encrypted` field converter.
@Slf4j
@Configuration
public class MongoEncryptionConfig {

  public final static List<String> DEKs = List.of("default_key", "auth_token_key");

  private final MongoKmsProvider kmsProvider;
  private final String keyVaultNamespace;
  private final boolean aotTraining;

  public MongoEncryptionConfig(
      MongoKmsProvider kmsProvider,
      @Value("${app.third-party.mongo.key-vault-db:encryption}") String keyVaultDb,
      @Value("${app.aot-training:false}") boolean aotTraining) {
    this.kmsProvider = kmsProvider;
    this.keyVaultNamespace = "%s.__keyVault".formatted(keyVaultDb);
    this.aotTraining = aotTraining;
  }

  /// The app client's CSFLE settings: auto-decrypts reads but never auto-encrypts writes
  /// (`bypassAutoEncryption`).
  AutoEncryptionSettings mkAutoEncryptionSettings() {
    // set up auto-decryption only - can remove if needed...
    return AutoEncryptionSettings.builder()
        .keyVaultNamespace(keyVaultNamespace)
        .kmsProviders(kmsProvider.mkKmsProviders())
        .bypassAutoEncryption(true)
        .build();
  }

  /// The `ClientEncryption` handle for creating/rotating DEKs and running explicit CSFLE ops against the vault. Every
  /// DEK in [#DEKs] exists once it is built (skipped during offline AOT training).
  @Bean
  ClientEncryption localClientEncryption(MongoClientSettings mongoClientSettings) {
    var encryptionSettings = ClientEncryptionSettings.builder()
        .keyVaultNamespace(keyVaultNamespace)
        .kmsProviders(kmsProvider.mkKmsProviders())
        .keyVaultMongoClientSettings(mongoClientSettings)
        .build();

    var clientEncryption = ClientEncryptions.create(encryptionSettings);
    if (!aotTraining) {
      ensureDataKeys(clientEncryption);
    }
    return clientEncryption;
  }

  /// Mints each missing DEK in [#DEKs] via the configured [MongoKmsProvider].
  private void ensureDataKeys(ClientEncryption clientEncryption) {
    var kmsProviderName = kmsProvider.providerName();
    var masterKey = kmsProvider.mkMasterKey();
    DEKs.forEach(dek -> {
      // setup mongo initial DEK, create if doesn't exist
      var key = Objects.requireNonNullElseGet(clientEncryption.getKeyByAltName(dek), () -> {
        var dataKeyOpts = new DataKeyOptions();
        dataKeyOpts.keyAltNames(List.of(dek));
        masterKey.ifPresent(dataKeyOpts::masterKey);

        var keyId = clientEncryption.createDataKey(kmsProviderName, dataKeyOpts);
        log.info("Created new DEK for {}", dek);
        return clientEncryption.getKey(keyId);
      });

      var docId = Objects.requireNonNull(key.get("_id"), "DEK document missing _id");
      log.info("DEK for `{}` in {} = {}", dek, kmsProviderName, docId.asBinary().asUuid());
    });
  }

  /// CSFLE property converter: encrypts/decrypts `@Encrypted` fields through the vault, defaulting to the
  /// `default_key` DEK when a field names none.
  @Bean
  MongoEncryptionConverter encryptingConverter(ClientEncryption clientEncryption) {
    var encryption = MongoClientEncryption.just(clientEncryption);
    // set fallback key if not provided
    var keyResolver = EncryptionKeyResolver.annotated(ctx -> EncryptionKey.keyAltName("default_key"));
    return new MongoEncryptionConverter(encryption, keyResolver);
  }

}
