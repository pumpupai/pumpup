package pumpup.core.integration;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.domain.integration.Secret;
import pumpup.domain.integration.SecretRepository;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;

/// The tenant's secrets: the settings-page edits and the name → value map the agent's sandbox gets.
@Service
@RequiredArgsConstructor
public class SecretService {

  private final SecretRepository secrets;
  private final AnalyticsService analytics;

  /// The current tenant's secrets.
  public List<Secret> list() {
    return secrets.findAll();
  }

  /// A new secret set by the caller; conflict when the name is already in use.
  public Secret create(String name, String value) {
    if (secrets.findByName(name).isPresent())
      throw new ConflictException("Secret already exists: %s".formatted(name));
    var principal = AuthUtils.getPrincipal();
    var secret = Secret.create(name, value, principal.userId());
    var inserted = secrets.insert(secret);
    capture("settings:secret_create", inserted);
    return inserted;
  }

  /// Replaces the value; the caller becomes `updatedBy`.
  public Secret rotate(ObjectId id, String value) {
    var userId = AuthUtils.getPrincipal().userId();
    var updated = secrets.updateById(id, s -> s.withValue(value).withUpdatedBy(userId));
    capture("settings:secret_rotate", updated);
    return updated;
  }

  /// Hard delete.
  public void delete(ObjectId id) {
    var secret = secrets.findByIdThrow(id);
    secrets.delete(secret);
    capture("settings:secret_delete", secret);
  }

  /// An analytics `settings:` event naming the secret, never its value.
  private void capture(String event, Secret secret) {
    analytics.capture(event, Map.of("secret_id", secret.id().toString(), "secret", secret.name()));
  }

  /// Name → value of every secret of the current tenant, as the sandbox environment takes it.
  public Map<String, String> loadEnv() {
    return secrets.findAll().stream().collect(Collectors.toMap(Secret::name, Secret::value));
  }
}
