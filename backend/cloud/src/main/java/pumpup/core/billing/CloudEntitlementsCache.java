package pumpup.core.billing;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import pumpup.common.auth.Plan;
import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;

/// Cached entitlements reader for this single-tenant pod (5m TTL in `ehcache.xml`), failing open on outage.
@Slf4j
@RequiredArgsConstructor
@Service
public class CloudEntitlementsCache {

  static final EntitlementsResp FAIL_OPEN = new EntitlementsResp(
      Plan.FREE.name(), false, true, 0.0, null, null, false);

  private final ControlPlaneApi controlPlaneApi;

  /// Returns cached entitlements (5m TTL); logs `WARN` and fails open if the Control Plane is unreachable.
  @Cacheable(value = "entitlements", key = "'tenant'")
  public EntitlementsResp get() {
    return fetch();
  }

  /// Fetches fresh entitlements and replaces the cached entry, so a billing change made in the portal shows at once.
  @CachePut(value = "entitlements", key = "'tenant'")
  public EntitlementsResp refresh() {
    return fetch();
  }

  /// Reads the Control Plane, failing open when it is unreachable.
  private EntitlementsResp fetch() {
    try {
      return controlPlaneApi.getEntitlements();
    } catch (RuntimeException e) {
      log.warn("Control Plane unreachable for entitlements; failing open", e);
      return FAIL_OPEN;
    }
  }

  /// Evicts the cached entitlements entry.
  @CacheEvict(value = "entitlements", allEntries = true)
  public void evict() {
  }
}
