package pumpup;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;

import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;
import pumpup.core.billing.BillingOperations;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.data.Upload;
import pumpup.domain.data.UploadRepository;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.ApiKeyPrincipal;
import pumpup.infra.auth.SpaUserPrincipal;
import pumpup.infra.config.CoreTestConfig;

/// Shared base for core `@SpringBootTest` integration tests on the `test,local` profile — tenant, user, and upload
/// seeding helpers plus test-thread auth setup, with zero cloud vendor dependencies.
@SpringBootTest(classes = Backend.class)
@Import(CoreTestConfig.class)
@ActiveProfiles({ "test", "local" })
@TestExecutionListeners(listeners = CoreTestConfig.MongoTestCleanupListener.class, mergeMode = TestExecutionListeners.MergeMode.MERGE_WITH_DEFAULTS)
public abstract class BaseIntegrationTest {

  @Autowired
  protected TenantStore tenantStore;

  @Autowired
  protected UserRepository userRepository;

  @Autowired
  protected UploadRepository uploadRepository;

  @Autowired
  protected BillingOperations billingOperations;

  @Autowired
  protected AnalyticsService analyticsService;

  /// Create the default test tenant and authenticate the test thread as its API-key agent.
  protected Tenant authAsAgent() {
    var tenant = mkTenant("org_test", "Test Org");
    setAgentAuth(tenant);
    return tenant;
  }

  /// Re-authenticate the test thread as the given tenant's agent (for cross-tenant switches mid-test).
  protected void setAgentAuth(Tenant tenant) {
    var principal = ApiKeyPrincipal.of(tenant.id(), tenant.extId(), "test-key", List.of(), Plan.CLOUD);
    AuthUtils.setNewAuthFromEmpty(
        new PreAuthenticatedAuthenticationToken(principal, null, principal.getAuthorities()));
  }

  /// Create a user in the tenant and authenticate the test thread as them.
  protected User authAsUser(Tenant tenant, String email, String fullName) {
    var user = userRepository.save(User.create("user_ext", email, fullName));
    AuthUtils.setNewAuthFromEmpty(AuthUtils.getAuthFromUser(user, tenant));
    return user;
  }

  /// Create a user named `name` without touching auth, for [#setUserAuth].
  protected User mkUser(Tenant tenant, String name) {
    return userRepository.save(User.create("user_" + name, name + "@test.dev", name + " user"));
  }

  /// An Authentication for `user` with org `role` — [AuthUtils#getAuthFromUser] always makes a member.
  protected Authentication mkUserAuth(User user, Role role) {
    var base = (SpaUserPrincipal) AuthUtils.getAuthFromUser(user, tenantStore.get()).getPrincipal();
    var authorities = List.<GrantedAuthority> of(new SimpleGrantedAuthority(role.authority()));
    var principal = new SpaUserPrincipal(base.userId(), base.tenantId(), base.extUserId(), base.extTenantId(), role,
        authorities, base.plan(), base.timezone(), base.locale(), base.jwt());
    return new PreAuthenticatedAuthenticationToken(principal, null, principal.getAuthorities());
  }

  /// Authenticate the test thread as `user` with org `role`.
  protected void setUserAuth(User user, Role role) {
    AuthUtils.setNewAuthFromEmpty(mkUserAuth(user, role));
  }

  /// A persisted unclaimed upload with a live orphan deadline — a claim target (no blob).
  protected Upload seedUpload(ObjectId tenantId) {
    var upload = Upload.create("u", "image/png", 12, "crc32c", "fake/path/x",
        Instant.parse("2030-01-01T00:00:00Z"));
    return uploadRepository.insert(upload);
  }

  /// Create a tenant without touching auth.
  protected Tenant mkTenant(String extId, String name) {
    return tenantStore.save(Tenant.create(extId, name));
  }

  /// `SecurityContextHolder` is thread-local and surefire reuses the JUnit thread, so a principal set
  /// up by one test class would otherwise leak into every later one in the same fork.
  @AfterEach
  void clearAuth() {
    AuthUtils.dropAuth();
  }

  /// Core SPI mocks are context singletons (`CoreTestConfig`), so stubs and invocations are dropped per test.
  @AfterEach
  void resetCoreMocks() {
    Mockito.reset(billingOperations, analyticsService);
  }
}
