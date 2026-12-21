package pumpup.io.rpc;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.core.integration.SecretService;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.infra.auth.AuthUtils;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.SecretDto.SecretCreateInput;
import pumpup.io.rpc.dto.SecretDto.SecretRotateInput;

import static org.junit.jupiter.api.Assertions.*;

/// The `secrets.*` procedures: the list row and who set it, the duplicate-name conflict, rotate, delete.
/// `@RequiresRole` is the dispatcher's, proven in [HitlEndpointTest].
class SecretsEndpointTest extends BaseIntegrationTest {

  @Autowired
  SecretsEndpoint endpoint;
  @Autowired
  SecretService service;

  Tenant tenant;

  @BeforeEach
  void setUp() {
    tenant = mkTenant("org_test", "Test Org");
    authAsAdmin("user_admin", "admin@test.dev", "Admin");
  }

  /// A new ADMIN user of the tenant becomes the caller.
  User authAsAdmin(String extId, String email, String name) {
    var user = userRepository.save(User.create(extId, email, name));
    var base = AuthUtils.getAuthFromUser(user, tenant);
    AuthUtils.setNewAuthFromEmpty(new PreAuthenticatedAuthenticationToken(base.getPrincipal(), null,
        List.of(new SimpleGrantedAuthority(Role.ADMIN.authority()))));
    return user;
  }

  /// The list row names the secret and who set it; a second create with the name is a conflict.
  @Test
  void createListsTheRowAndRefusesADuplicateName() {
    var id = endpoint.create(new SecretCreateInput("STRIPE_KEY", "sk_test_12345678")).id();

    var row = endpoint.list(new Unit()).items().getFirst();
    assertEquals(id, row.id());
    assertEquals("STRIPE_KEY", row.name());
    assertEquals("Admin", row.updatedByName());

    var duplicate = new SecretCreateInput("STRIPE_KEY", "sk_test_87654321");
    assertThrows(ConflictException.class, () -> endpoint.create(duplicate));
    assertEquals(Map.of("STRIPE_KEY", "sk_test_12345678"), service.loadEnv());
  }

  /// Rotate replaces the value and records the caller; delete removes the secret.
  @Test
  void rotateReplacesTheValueAndDeleteRemovesIt() {
    var id = endpoint.create(new SecretCreateInput("STRIPE_KEY", "sk_test_12345678")).id();

    var second = authAsAdmin("user_admin2", "admin2@test.dev", "Second Admin");
    endpoint.rotate(new SecretRotateInput(id, "sk_test_87654321"));
    var row = endpoint.list(new Unit()).items().getFirst();
    assertEquals(second.id(), row.updatedBy());
    assertEquals(Map.of("STRIPE_KEY", "sk_test_87654321"), service.loadEnv());

    endpoint.delete(new IdWrapper(id));
    assertTrue(endpoint.list(new Unit()).items().isEmpty());
  }
}
