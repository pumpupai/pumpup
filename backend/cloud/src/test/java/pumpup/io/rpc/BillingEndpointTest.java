package pumpup.io.rpc;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

import pumpup.BaseIntegrationTest;
import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;
import pumpup.controlplane.contract.ControlPlaneTypes.EntitlementsResp;
import pumpup.core.billing.BillingOperations.BillingStatus;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.infra.auth.AuthUtils;
import pumpup.io.rpc.dto.CommonDto.Unit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/// The `billing.status` procedure against the mocked Control Plane: projects entitlements and external portal URL.
class BillingEndpointTest extends BaseIntegrationTest {

  @Autowired
  BillingEndpoint endpoint;

  private Tenant tenant;

  @BeforeEach
  void setUp() {
    tenant = mkTenant("org_test", "Test Org");
    var user = userRepository.save(User.create("user_admin", "admin@test.dev", "Admin"));
    var base = AuthUtils.getAuthFromUser(user, tenant);
    AuthUtils.setNewAuthFromEmpty(new PreAuthenticatedAuthenticationToken(base.getPrincipal(), null,
        List.of(new SimpleGrantedAuthority(Role.ADMIN.authority()))));
  }

  /// A status read skips the cached entry and replaces it, so a billing change made in the portal shows at once.
  @Test
  void statusRefreshesCachedEntitlements() {
    var nextAt = Instant.parse("2024-02-01T00:00:00Z");
    entitlementsCache.evict();
    when(controlPlaneApi.getEntitlements()).thenReturn(new EntitlementsResp(
        Plan.FREE.name(), true, false, 0.0, null, null, false));
    entitlementsCache.get();

    var paid = new EntitlementsResp(Plan.PRO.name(), false, true, 12.5, Plan.FREE.name(), nextAt, true);
    when(controlPlaneApi.getEntitlements()).thenReturn(paid);

    assertEquals(
        new BillingStatus(Plan.PRO, true, false, true, 12.5, Plan.FREE, nextAt, "http://localhost:8180/billing"),
        endpoint.status(new Unit()));
    assertEquals(paid, entitlementsCache.get(), "the run gate reads the refreshed entry");
  }
}
