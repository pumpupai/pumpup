package pumpup.domain.project;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.data.mongodb.core.EncryptionAlgorithms;
import org.springframework.data.mongodb.core.mapping.ExplicitEncrypted;

import com.pumpup.jrpc.api.RpcUnion;

/// How a call to an agent's webhook URL authenticates, as the project owner set it. Secrets under CSFLE; sent by the
/// owner,
/// never returned.
@RpcUnion
public sealed interface WebhookAuth {

  /// An org API key as `Authorization: Bearer`; dedupes on `Idempotency-Key`.
  record ApiKey() implements WebhookAuth {
  }

  /// No check: the URL is the secret.
  ///
  /// @param eventIdHeader Header whose value dedupes a redelivery, such as `X-GitHub-Delivery`; null = none.
  record Open(@Nullable String eventIdHeader) implements WebhookAuth {
  }

  /// HMAC-SHA256 of the raw body, sent in a header.
  ///
  /// @param header Header holding the signature.
  /// @param prefix Text before the signature in the header, such as `sha256=`; `""` for none.
  /// @param eventIdHeader As on [Open].
  record Hmac(
      @NotBlank String header,
      @NotNull Encoding encoding,
      @NotNull String prefix,
      @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") @NotBlank String secret,
      @Nullable String eventIdHeader) implements WebhookAuth {
  }

  /// The Standard Webhooks headers (or Svix's `svix-*` names), signed with a `whsec_` key; dedupes on the id.
  record StandardWebhooks(
      @ExplicitEncrypted(algorithm = EncryptionAlgorithms.AEAD_AES_256_CBC_HMAC_SHA_512_Random, keyAltName = "auth_token_key") @NotNull @Pattern(regexp = "whsec_.+") String secret)
      implements
        WebhookAuth {
  }

  /// How an [Hmac] signature is written in its header.
  enum Encoding {
    HEX,
    BASE64
  }
}
