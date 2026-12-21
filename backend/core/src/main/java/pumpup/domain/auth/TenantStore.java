package pumpup.domain.auth;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;

/// Persistence for this instance's singleton [Tenant] document, cached in memory after first load.
@Component
@RequiredArgsConstructor
public class TenantStore {

  private final MongoTemplate mongoTemplate;
  private volatile @Nullable Tenant cached;

  /// Returns the singleton tenant, or empty before the first sign-in initializes it.
  public Optional<Tenant> find() {
    var tenant = cached;
    if (tenant != null)
      return Optional.of(tenant);
    var loaded = mongoTemplate.findOne(new Query(), Tenant.class);
    if (loaded != null)
      cached = loaded;
    return Optional.ofNullable(loaded);
  }

  /// Returns the singleton tenant, throwing 404 if not yet initialized.
  public Tenant get() {
    return find().orElseThrow(() -> new ResourceNotFoundException("Tenant not initialized"));
  }

  /// Persists (inserts or replaces) the singleton tenant document and refreshes the cache.
  public Tenant save(Tenant tenant) {
    var saved = mongoTemplate.save(tenant);
    cached = saved;
    return saved;
  }

  /// Loads the singleton tenant, applies `fn`, and saves the result.
  public Tenant update(UnaryOperator<Tenant> fn) {
    return save(fn.apply(get()));
  }

  /// Drops the cached tenant; used by test cleanup after wiping Mongo collections.
  public void evict() {
    cached = null;
  }
}
