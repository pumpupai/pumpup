package pumpup.core.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.Nulls;

import org.apache.commons.codec.digest.HmacAlgorithms;
import org.apache.commons.codec.digest.HmacUtils;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import pumpup.common.util.WebhookHelpers;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.UnauthorizedException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.project.WebhookAuth;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.ApiKeyVerifier;

/// Starts runs from calls to agents' webhook URLs, each checked against the mode the project owner set.
@Service
@RequiredArgsConstructor
public class WebhookTriggerService {

  private static final String BAD_SIGNATURE = "Bad webhook signature";

  private final AgentRepository agentRepository;
  private final TenantStore tenantStore;
  private final ApiKeyVerifier apiKeyVerifier;
  private final EventIngestService eventIngestService;
  private final ObjectMapper objectMapper;
  private final Clock clock;
  /// Body parser, built on first use (a blank final can't be read in a field initializer).
  private final LazyConstant<ObjectMapper> bodyMapper = LazyConstant.of(this::mkBodyMapper);

  /// The project mapper, keeping the `null` values that JacksonConfig fails on: a sender's free-form JSON is not
  /// our wire.
  private ObjectMapper mkBodyMapper() {
    return objectMapper.rebuild().changeDefaultNullHandling(v -> v.withContentNulls(Nulls.SET)).build();
  }

  /// Start a run whose input data is the JSON object `body`; a repeated event id returns the run it already created.
  /// Unknown agent, webhook off or wrong token → 404, failed check → 401, a body that is not a JSON object → 400.
  public Run createRun(ObjectId agentId, UUID token, HttpHeaders headers, byte[] body) {
    // no principal yet, so the lookup is by id across tenants; an agent whose webhook is off has no token
    var agent = agentRepository.findById(agentId)
        .filter(a -> token.equals(a.webhookToken()))
        .orElseThrow(() -> new ResourceNotFoundException("No webhook at this URL"));
    var eventId = verify(agent, headers, body);
    var input = new RunData(readData(body), List.of(), "");
    var tenant = tenantStore.get();
    return AuthUtils.callAsOrg(tenant, () -> eventIngestService.createWebhookRun(agent, input, eventId.orElse(null)));
  }

  /// Check the call against the agent's mode; returns the event id to dedupe on, when the call has one.
  private Optional<String> verify(Agent agent, HttpHeaders headers, byte[] body) {
    return switch (agent.webhookAuth()) {
      case WebhookAuth.ApiKey() -> {
        verifyApiKey(headers);
        yield Optional.ofNullable(headers.getFirst("Idempotency-Key"));
      }
      case WebhookAuth.Open(var eventIdHeader) -> findEventId(headers, eventIdHeader);
      case WebhookAuth.Hmac hmac -> {
        verifyHmac(hmac, headers, body);
        yield findEventId(headers, hmac.eventIdHeader());
      }
      case WebhookAuth.StandardWebhooks(var secret) -> {
        var id = requireStandardHeader(headers, "id");
        verifyStandardWebhooks(secret, id, headers, body);
        yield Optional.of(id);
      }
    };
  }

  /// The `Authorization: Bearer` key is a live org API key.
  private void verifyApiKey(HttpHeaders headers) {
    var ok = Optional.ofNullable(headers.getFirst(HttpHeaders.AUTHORIZATION))
        .filter(value -> value.startsWith("Bearer "))
        .flatMap(value -> apiKeyVerifier.findPrincipal(value.substring("Bearer ".length())))
        .isPresent();
    if (!ok) {
      throw new UnauthorizedException("Missing, invalid, revoked, or expired API key");
    }
  }

  /// The signature header is `prefix` + the encoded HMAC-SHA256 of the raw body under the secret.
  private static void verifyHmac(WebhookAuth.Hmac hmac, HttpHeaders headers, byte[] body) {
    var given = requireHeader(headers, hmac.header());
    var expected = new HmacUtils(HmacAlgorithms.HMAC_SHA_256, hmac.secret().getBytes(StandardCharsets.UTF_8))
        .hmac(body);
    if (!given.startsWith(hmac.prefix())) {
      throw new UnauthorizedException(BAD_SIGNATURE);
    }
    // decode theirs and compare bytes, so hex case and base64 padding don't matter
    var encoded = given.substring(hmac.prefix().length());
    byte[] signature;
    try {
      signature = switch (hmac.encoding()) {
        case HEX -> HexFormat.of().parseHex(encoded);
        case BASE64 -> Base64.getDecoder().decode(encoded);
      };
    } catch (IllegalArgumentException e) {
      throw new UnauthorizedException(BAD_SIGNATURE);
    }
    if (!MessageDigest.isEqual(signature, expected)) {
      throw new UnauthorizedException(BAD_SIGNATURE);
    }
  }

  /// The signature header signs this delivery, within the 5-minute window.
  private void verifyStandardWebhooks(String secret, String id, HttpHeaders headers, byte[] body) {
    var timestamp = requireStandardHeader(headers, "timestamp");
    var signature = requireStandardHeader(headers, "signature");
    boolean signed;
    try {
      signed = WebhookHelpers.isStandardWebhooksSigned(secret, id, timestamp, body, signature, clock.instant());
    } catch (IllegalArgumentException e) {
      // a timestamp that is not a number, or a signature that is not base64
      throw new UnauthorizedException(BAD_SIGNATURE);
    }
    if (!signed) {
      throw new UnauthorizedException(BAD_SIGNATURE);
    }
  }

  /// The Standard Webhooks header `webhook-<name>`, or `svix-<name>` from a sender that uses Svix's names.
  private static String requireStandardHeader(HttpHeaders headers, String name) {
    return Optional.ofNullable(headers.getFirst("webhook-%s".formatted(name)))
        .or(() -> Optional.ofNullable(headers.getFirst("svix-%s".formatted(name))))
        .orElseThrow(() -> new UnauthorizedException("Missing webhook-%s header".formatted(name)));
  }

  /// The value of `name`, which the sender's mode always sends.
  private static String requireHeader(HttpHeaders headers, String name) {
    return Optional.ofNullable(headers.getFirst(name))
        .orElseThrow(() -> new UnauthorizedException("Missing %s header".formatted(name)));
  }

  /// The value of the owner's event id header; empty when none is set or the call lacks it.
  private static Optional<String> findEventId(HttpHeaders headers, @Nullable String eventIdHeader) {
    return Optional.ofNullable(eventIdHeader).map(headers::getFirst);
  }

  /// Parse the body as a JSON object; anything else is a 400.
  private Document readData(byte[] body) {
    try {
      return Optional.ofNullable(bodyMapper.get().readValue(body, Document.class))
          .orElseThrow(() -> new ValidationException("The body must be a JSON object"));
    } catch (JacksonException e) {
      throw new ValidationException("The body must be a JSON object: %s".formatted(e.getOriginalMessage()));
    }
  }
}
