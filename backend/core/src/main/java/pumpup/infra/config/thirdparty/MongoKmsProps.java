package pumpup.infra.config.thirdparty;

import org.springframework.boot.context.properties.ConfigurationProperties;

/// Mongo CSFLE key-management config (`app.third-party.mongo`).
///
/// `kms-provider` picks the `MongoKmsProvider` bean: `local`, or one a build adds.
///
/// @param localEncryptionKey Base64 of the 96-byte master key the `local` provider uses.
@ConfigurationProperties(prefix = "app.third-party.mongo")
public record MongoKmsProps(
    String localEncryptionKey) {
}
