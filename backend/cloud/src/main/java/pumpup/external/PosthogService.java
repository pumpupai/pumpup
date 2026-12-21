package pumpup.external;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import com.posthog.server.PostHog;
import com.posthog.server.PostHogCaptureOptions;
import com.posthog.server.PostHogConfig;
import com.posthog.server.PostHogInterface;
import org.bson.types.ObjectId;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.infra.auth.CurrentUserService;
import pumpup.infra.auth.PUPrincipal;
import pumpup.infra.auth.SystemPrincipal;
import pumpup.infra.config.thirdparty.PosthogProps;

/// PostHog analytics + error-tracking client — event capture, user/group identify, exception capture;
/// `TestConfig` mocks this bean. Open question: distinct id should be ext id/phone or the internal db id.
@Slf4j
@RequiredArgsConstructor
@Service
public class PosthogService implements AnalyticsService {

  private final Clock clock;
  private final CurrentUserService currentUserService;
  private final TenantStore tenantStore;
  private final UserRepository userRepository;
  private final PosthogProps posthogProps;

  private static final String POSTHOG_HOST = "https://numbers.pumpup.com"; // "https://us.i.posthog.com";
  // dummy id used for group identify events
  private static final String POSTHOG_GROUP_ID = "PUMPUP_GROUP_EVENT_XYZ";

  private PostHogInterface posthog;

  /// Boots the PostHog client.
  @PostConstruct
  public void init() {
    log.info("Starting posthog");
    PostHogConfig config = PostHogConfig
        .builder(posthogProps.apiKey())
        .host(POSTHOG_HOST)
        // .debug(true)
        .build();

    posthog = PostHog.with(config);
  };

  /// Flushes buffered events and closes the client on shutdown.
  @PreDestroy
  public void destroy() {
    log.info("Shutting down posthog");

    posthog.flush(); // send any remaining events
    posthog.close(); // shut down the client
  }

  /// Capture a server-side fault in PostHog error tracking, attributed to the current user/tenant when present.
  /// `surface` tags the origin (rest / rpc / scheduled / async); never throws — capture must not break the caller.
  public void captureException(Throwable ex, String surface) {
    captureException(ex, surface, Map.of());
  }

  /// Capture a server-side fault in PostHog error tracking, attributed to the current user/tenant when present.
  /// `surface` tags the origin (rest / rpc / scheduled / async); never throws — capture must not break the caller.
  public void captureException(Throwable ex, String surface, Map<String, Object> context) {
    try {
      var principal = currentUserService.getPrincipal();
      var distinctId = principal.map(p -> p.userId().toString()).orElse(null);
      var props = new HashMap<String, Object>(context);
      props.put("surface", surface);
      principal.ifPresent(p -> props.put("$groups", Map.of("company", p.tenantId().toString())));
      posthog.captureException(ex, distinctId, props);
    } catch (Exception e) {
      log.warn("Failed to capture exception in PostHog", e);
    }
  }

  /// Captures an event for an explicit user — no auth required (e.g. onboarding hooks).
  public void capture(String event, User user) {
    capture(user.id().toString(), event, tenantStore.get().id(), Map.of());
  }

  public void capture(String event) {
    capture(event, Map.of());
  }

  /// Captures a tenant-scoped event for the current principal; silently skipped if none is authenticated. See
  /// [PostHog naming conventions](https://posthog.com/docs/product-analytics/best-practices#suggested-naming-guide).
  public void capture(String event, Map<String, Object> data) {
    currentUserService.getPrincipal()
        .ifPresent(p -> capture(event, data, p));
  }

  /// Captures an event for an explicit principal, for callers outside the request-scoped auth context. An API-key
  /// or system principal has no person behind it, so the tenant is the distinct id.
  public void capture(String event, Map<String, Object> properties, PUPrincipal p) {
    log.debug("Capturing event `{}` for user={}", event, p.userId());
    var actor = p.userId().equals(SystemPrincipal.SYSTEM_USER_ID) ? p.tenantId() : p.userId();
    capture(actor.toString(), event, p.tenantId(), properties);
  }

  /// Captures an event with no acting user, attributed to the tenant: it is the distinct id and the company group.
  public void captureForTenant(String event, ObjectId tenantId, Map<String, Object> properties) {
    // a person per tenant: PostHog drops the group from a personless event (PostHog#49905)
    capture(tenantId.toString(), event, tenantId, properties);
  }

  /// Captures an event for a user outside the request-scoped auth context (a decision replayed after commit).
  public void captureForUser(String event, ObjectId tenantId, ObjectId userId, Map<String, Object> properties) {
    capture(userId.toString(), event, tenantId, properties);
  }

  /// One capture under the tenant's company group.
  private void capture(String distinctId, String event, ObjectId tenantId, Map<String, Object> properties) {
    var captureOpts = PostHogCaptureOptions.builder()
        .properties(properties)
        .groups(Map.of("company", tenantId.toString()));
    posthog.capture(distinctId, event, captureOpts.build());
  }

  /// Identifies a user in PostHog — always-current props plus a set-once join date; called on user create/changes.
  public void userIdentify(User user) {
    // identify the user
    posthog.identify(user.id().toString(),
        // allow re-setting
        Map.of(
            "ext_id", user.extId(),
            "email", user.email(),
            "name", user.fullName(),
            // "db_id", user.id(),
            "short_name", user.shortName(),
            "is_active", user.isActive()
        //"roles", user.getRoles()
        ),
        // set once
        Map.of(
            "date_joined", LocalDate.now(clock).format(DateTimeFormatter.ISO_LOCAL_DATE)));
  }

  /// Identifies the tenant as a PostHog group — called on tenant create and user-count changes.
  public void groupIdentify(Tenant tenant) {
    var createdAt = tenant.createdAt();
    var dateJoined = createdAt != null
        ? createdAt.atZone(ZoneOffset.UTC).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
        : "";
    var numUsers = userRepository.count();

    posthog.group(POSTHOG_GROUP_ID, "company", tenant.id().toString(),
        Map.of(
            "ext_id", tenant.extId(),
            "name", tenant.name(),
            "date_joined", dateJoined,
            "num_users", numUsers));
  }

  /* Helpers *****************************************/

  /// React to new-user creation: identify + track.
  @EventListener
  public void onUserCreated(AppEvents.UserCreated e) {
    var user = e.user();
    userIdentify(user);
    capture("user:user_create", user);
  }

  /// React to new-tenant creation: group-identify + track.
  @EventListener
  public void onTenantCreated(AppEvents.TenantCreated e) {
    groupIdentify(e.tenant());
    capture("user:tenant_create", e.user());
  }
}
