package pumpup.infra.auth.clerk;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;

import pumpup.common.auth.Plan;
import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyReq;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyResp;
import pumpup.core.billing.CloudEntitlementsCache;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.infra.auth.ApiKeyPrincipal;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/// Unit tests for [ApiKeyHandler]: Control Plane verification, configured tenant lookup, caching, and rejection.
@ExtendWith(MockitoExtension.class)
class ApiKeyHandlerTest {

  private static final ControlPlaneProps CP_PROPS = new ControlPlaneProps(
      "https://cloud.pumpup.com", Path.of("/var/run/secrets/control-plane/token"), "org_acme");

  @Mock
  ControlPlaneApi controlPlaneApi;
  @Mock
  CloudEntitlementsCache entitlementsCache;
  @Mock
  TenantStore tenantStore;

  @Test
  void introspectResolvesValidKeyAndCachesResult() {
    var tenantId = new ObjectId();
    var tenant = Tenant.create("org_acme", "Acme").withId(tenantId);
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("ak_valid")))
        .thenReturn(new VerifyApiKeyResp(true, "CI Key", List.of("triggers:write")));
    when(entitlementsCache.get()).thenReturn(new EntitlementsResp("PRO", false, true, 100.0, null, null, true));
    when(tenantStore.find()).thenReturn(Optional.of(tenant));

    var handler = new ApiKeyHandler(controlPlaneApi, entitlementsCache, CP_PROPS, tenantStore);
    var first = (ApiKeyPrincipal) handler.introspect("ak_valid");
    var second = (ApiKeyPrincipal) handler.introspect("ak_valid");

    assertThat(first.tenantId()).isEqualTo(tenantId);
    assertThat(first.extTenantId()).isEqualTo("org_acme");
    assertThat(first.plan()).isEqualTo(Plan.PRO);
    assertThat(second).isEqualTo(first);
    verify(controlPlaneApi, times(1)).verifyApiKey(any());
  }

  @Test
  void introspectRejectsInvalidKey() {
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("ak_bad")))
        .thenReturn(new VerifyApiKeyResp(false, null, List.of()));

    var handler = new ApiKeyHandler(controlPlaneApi, entitlementsCache, CP_PROPS, tenantStore);
    assertThatThrownBy(() -> handler.introspect("ak_bad")).isInstanceOf(BadOpaqueTokenException.class);
  }
}
