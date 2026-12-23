package pumpup.infra.auth;

import module java.base;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.bson.types.ObjectId;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.util.Assert;

import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;

/// Static, non-bean access to `SecurityContextHolder` plus scoped-value auth propagation for
/// virtual-thread hops. See [CurrentUserService] for the bean-based, `Optional`-returning equivalent.
@Slf4j
public final class AuthUtils {
  private AuthUtils() {
  }

  /// The current request's [Authentication], carried across a scoped-value boundary (e.g. a forked virtual thread).
  public static final ScopedValue<Authentication> authToken = ScopedValue.newInstance();

  /// Set the auth in `SecurityContextHolder` from the currently bound scoped values.
  /// NOTE — works only with structured concurrency, not `mapConcurrent`.
  public static void setNewAuthFromScope() {
    Assert.isTrue(authToken.isBound(), "auth token not bound, call from a scoped thread");
    var token = authToken.get();
    setNewAuthFromEmpty(token);
    log.debug("Set the user token in a scoped thread");
  }

  /// Set `auth` into a fresh, empty security context, replacing whatever context was current.
  public static void setNewAuthFromEmpty(Authentication auth) {
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(auth);
    SecurityContextHolder.setContext(context);
  }

  /// Mutate the current `SecurityContextHolder` context to hold `auth`, in place.
  public static void setCurrentAuthExplicitly(Authentication auth) {
    SecurityContextHolder.getContext().setAuthentication(auth);
    log.debug("Set the user token directly");
  }

  // scoped value helpers
  /// Run `f` on the calling thread with the current auth captured into a scoped value, for a
  /// nested virtual-thread hop that needs [#setNewAuthFromScope] to still resolve a principal.
  public static <R> R callWithAuth(Supplier<R> f) {
    var token = AuthUtils.getAuth();
    return ScopedValue.where(AuthUtils.authToken, token).call(() -> {
      AuthUtils.setNewAuthFromScope();
      return f.get();
    });
  }

  /// `Runnable` counterpart to [#callWithAuth].
  public static void runWithAuth(Runnable f) {
    var token = AuthUtils.getAuth();
    ScopedValue.where(AuthUtils.authToken, token).run(() -> {
      AuthUtils.setNewAuthFromScope();
      f.run();
    });
  }

  /// Run `f` under the tenant's system principal ([#getOrgSystemToken]); the caller's auth comes back after.
  public static <R> R callAsOrg(Tenant tenant, Supplier<R> f) {
    var context = SecurityContextHolder.getContext();
    setNewAuthFromEmpty(getOrgSystemToken(tenant));
    try {
      return f.get();
    } finally {
      SecurityContextHolder.setContext(context);
    }
  }

  public static void dropAuth() {
    //SecurityContextHolder.getContext().setAuthentication(null);
    SecurityContextHolder.clearContext();
  }

  /// Get the auth from the `SecurityContextHolder`.
  /// See [CurrentUserService] for the bean-based approach.
  public static @Nullable Authentication getAuth() {
    return SecurityContextHolder.getContext().getAuthentication();
  }

  /// Return the (correctly typed) principal/user from scope.
  /// See [CurrentUserService] for the bean-based approach.
  public static PUPrincipal getPrincipal() {
    var auth = getAuth();
    var p = CurrentUserService.getPrincipalFromAuthentication(auth);
    return Objects.requireNonNull(p, "principal is null");
  }

  /// The current request's tenant — shorthand for `getPrincipal().tenantId()`.
  public static ObjectId currentTenantId() {
    return getPrincipal().tenantId();
  }

  /// Set the auth directly from a known `User` — used by webhook handlers acting as that user.
  /// NOTE — **dangerous**: mutates the current botState. Only call where the current thread's auth
  /// will not change again afterward.
  public static PUPrincipal setAuthFromUser(User user, Tenant tenant) {
    var authToken = getAuthFromUser(user, tenant);
    setCurrentAuthExplicitly(authToken);
    var principal = Objects.requireNonNull(authToken.getPrincipal());
    return (PUPrincipal) principal;
  }

  /// Mint an Authentication for a known User entity (e.g. webhook handlers acting as the user).
  /// Wraps a synthetic Jwt with user fields so `SpaUserPrincipal`'s claim accessors keep working.
  public static Authentication getAuthFromUser(User user, Tenant tenant) {
    var role = Role.MEMBER;
    Collection<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(role.authority()));
    // the synthetic token never reaches JWT validation — the Authentication is built directly, not decoded
    var jwt = Jwt.withTokenValue("system-internal")
        .header("alg", "none")
        .subject(user.extId())
        .claim("email", user.email())
        .claim("fn", user.fullName())
        .claim("o", Map.of(
            "id", tenant.extId(),
            "name", tenant.name()))
        .issuedAt(Instant.now())
        .expiresAt(Instant.now().plusSeconds(3600))
        .build();
    var principal = new SpaUserPrincipal(
        user.id(), tenant.id(), user.extId(), tenant.extId(), role,
        authorities, Plan.CLOUD, user.timezone(), user.locale(), jwt);
    return new PreAuthenticatedAuthenticationToken(principal, null, principal.getAuthorities());
  }

  /// Mint a service-account Authentication for tenant-scoped system tasks (webhooks, scheduled jobs).
  /// Not tied to a User — uses [SystemPrincipal] with a sentinel userId.
  public static Authentication getOrgSystemToken(Tenant tenant) {
    var principal = new SystemPrincipal(tenant.id(), tenant.extId(), Plan.CLOUD);
    return new PreAuthenticatedAuthenticationToken(principal, null, principal.getAuthorities());
  }

  // User Timezone related functionality
  public static ZoneId getUserTimezone() {
    var t = getPrincipal().timezone();
    return t; //ZoneId.of(t);
  }

  public static Locale getUserLocale() {
    var l = getPrincipal().locale();
    return l; //Locale.forLanguageTag(l);
  }

  public static ZonedDateTime nowInUserTimezone() {
    return ZonedDateTime.now(getUserTimezone());
  }

  public static ZonedDateTime convertToUserTimezone(Instant instant) {
    return instant.atZone(getUserTimezone());
  }

  public static Instant convertFromUserTimezone(LocalDateTime dateTime) {
    return dateTime.atZone(getUserTimezone()).toInstant();
  }

  public static Instant convertFromUserTimezone(LocalDate date) {
    return convertFromUserTimezone(date.atStartOfDay());
  }

  public static LocalDate getCurrentDateForUser() {
    return LocalDate.now(getUserTimezone());
  }

}
