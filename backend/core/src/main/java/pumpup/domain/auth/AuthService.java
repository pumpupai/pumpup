package pumpup.domain.auth;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import pumpup.domain.auth.AuthTypes.AuthUser;
import pumpup.domain.auth.Tenant.TenantProps;
import pumpup.external.AppEvents;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;

/// Creates and deletes [User]s and [Tenant]s from auth-provider identity, caches the [AuthUser] every request's
/// principal is built from, and carries the other user/tenant mutations that aren't a plain field update.
@Slf4j
@RequiredArgsConstructor
@Service
public class AuthService {

  /// How long a cached identity lives before the next DB read; a plan change evicts sooner.
  private static final Duration IDENTITY_TTL = Duration.ofMinutes(30);

  private final UserRepository userRepository;
  private final TenantStore tenantStore;
  private final AnalyticsService analytics;
  private final ApplicationEventPublisher events;

  /// External user id → identity. Caffeine, not an Ehcache region: a plan change evicts by tenant predicate.
  private final Cache<String, AuthUser> authUsers = Caffeine.newBuilder()
      .expireAfterWrite(IDENTITY_TTL)
      .maximumSize(10_000)
      .build();

  /// Finds the user (and its tenant) for `extId`, creating either that's missing.
  @SneakyThrows
  private User findCreateUser(String extId, String extTenantId,
      String orgName, String email, String fullName) {
    return userRepository.findByExtId(extId)
        .orElseGet(() -> doCreateUser(extId, extTenantId, orgName, email, fullName));
  }

  /// Inserts the user, and first its tenant when that is missing, then publishes the created events.
  private User doCreateUser(String extId, String extTenantId, String orgName, String email, String fullName) {
    // no lock: two different users for the same new tenant colliding in this window is accepted as unlikely
    // tenant first, so a brand-new user always has a tenant to attach to
    var knownTenant = tenantStore.find();
    var tenantCreated = knownTenant.isEmpty();
    var tenant = knownTenant.orElseGet(() -> tenantStore.save(Tenant.create(extTenantId, orgName)));

    // then the user itself
    var newUser = User.create(extId, email, fullName);
    var user = userRepository.insert(newUser);

    // fan out third-party side-effects (analytics identify, billing provisioning) via events
    if (tenantCreated) {
      log.info("Creating new tenant: {} (ext: {})", tenant.id(), extTenantId);
      events.publishEvent(new AppEvents.TenantCreated(tenant, user));
    }
    log.info("Creating new user: {} (ext: {}), for tenant {}", user.id(), extId, tenant.id());
    events.publishEvent(new AppEvents.UserCreated(user));

    return user;
  }

  // Cached identity

  /// The identity for `extId`, cached; a miss find-or-creates the user (and, first time, the tenant).
  public AuthUser findCreateAuthUser(String extId, String extTenantId, String orgName, String email,
      String fullName) {
    return authUsers.get(extId, _ -> {
      var user = findCreateUser(extId, extTenantId, orgName, email, fullName);
      return AuthUser.of(user, tenantStore.get());
    });
  }

  // User Domain Services

  /// The users of `ids`.
  public List<User> findUsers(Collection<ObjectId> ids) {
    return userRepository.findAllById(ids);
  }

  /// The ids of every user in the org.
  public Set<ObjectId> findOrgUserIds() {
    return userRepository.findAllIds();
  }

  /// User-id → display name for a set of ids.
  public Map<ObjectId, String> findDisplayNames(Collection<ObjectId> ids) {
    return userRepository.findAllById(ids).stream().collect(Collectors.toMap(User::id, User::fullName));
  }

  /// Deletes the user with the given external id and, via [AppEvents.UserDeleted], their place on projects; one we
  /// never
  /// saw is logged and dropped (the auth provider's delete webhook also reports users of other environments).
  public void deleteUser(String extId) {
    userRepository.findByExtId(extId).ifPresentOrElse(user -> {
      userRepository.delete(user.id());
      authUsers.invalidate(extId);
      AuthUtils.setCurrentAuthExplicitly(AuthUtils.getOrgSystemToken(tenantStore.get()));
      events.publishEvent(new AppEvents.UserDeleted(user));
      log.info("Deleting user: {} (ext: {})", user.id(), extId);
      analytics.capture("user:user_delete");
    }, () -> log.info("Ignoring delete of unknown user {}", extId));
  }

  /// Deletes each user whose external id is not in `memberExtIds`, the org's members.
  public void deleteFormerMembers(Set<String> memberExtIds) {
    userRepository.findAll().stream()
        .map(User::extId)
        .filter(Predicate.not(memberExtIds::contains))
        .forEach(this::deleteUser);
  }

  // Tenant Domain Services
  /// The tenant's settings.
  public TenantProps findTenantProps() {
    return tenantStore.get().tenantProps();
  }

  /// Replaces the tenant's settings.
  public void updateTenantProps(TenantProps props) {
    tenantStore.update(t -> t.withTenantProps(props));
  }
}
