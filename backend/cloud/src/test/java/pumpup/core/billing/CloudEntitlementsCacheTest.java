package pumpup.core.billing;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/// Unit tests for [CloudEntitlementsCache]: returns live entitlements and fails open when Control Plane throws.
@ExtendWith(MockitoExtension.class)
class CloudEntitlementsCacheTest {

  @Mock
  ControlPlaneApi controlPlaneApi;

  @Test
  void returnsLiveEntitlements() {
    var live = new EntitlementsResp("PRO", false, true, 500.0, null, null, true);
    when(controlPlaneApi.getEntitlements()).thenReturn(live);

    var cache = new CloudEntitlementsCache(controlPlaneApi);
    assertThat(cache.get()).isEqualTo(live);
  }

  @Test
  void failsOpenWhenControlPlaneIsUnreachable() {
    when(controlPlaneApi.getEntitlements()).thenThrow(new RuntimeException("control plane down"));

    var cache = new CloudEntitlementsCache(controlPlaneApi);
    var fallback = cache.get();
    assertThat(fallback.plan()).isEqualTo("FREE");
    assertThat(fallback.canStartRun()).isTrue();
    assertThat(fallback.delinquent()).isFalse();
  }
}
