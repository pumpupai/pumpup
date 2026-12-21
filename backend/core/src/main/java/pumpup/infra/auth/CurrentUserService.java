package pumpup.infra.auth;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.stereotype.Component;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;

/// Bean-based, `Optional`-returning equivalent of [AuthUtils] — accesses the security context via an
/// injected [SecurityContextHolderStrategy] (the current Spring Security recommendation) rather than
/// [org.springframework.security.core.context.SecurityContextHolder]'s static methods.
@Slf4j
@RequiredArgsConstructor
@Component
public class CurrentUserService {

  /// The strategy used to fetch the security context (never `null`).
  private final SecurityContextHolderStrategy securityContextHolderStrategy;
  private final UserRepository userRepository;
  private final TenantStore tenantStore;

  public Optional<String> getUserName() {
    return getPrincipal().map(PUPrincipal::getUsername);
  }

  /// The currently authenticated principal, if any resolves to a [PUPrincipal].
  /// See [#requirePrincipal()] where authentication is mandatory.
  public Optional<PUPrincipal> getPrincipal() {
    return Optional.ofNullable(
        getPrincipalFromAuthentication(securityContextHolderStrategy.getContext().getAuthentication()));
  }

  /// Like [#getPrincipal()], but throws when there is no authenticated [PUPrincipal] — for endpoints
  /// that require authentication.
  public PUPrincipal requirePrincipal() {
    return getPrincipal().orElseThrow(() -> new AuthenticationCredentialsNotFoundException("No current user"));
  }

  /// Current request's tenant id for the Bucket4j per-tenant `cache-key` SpEL (any principal on the
  /// rate-limited surfaces — org-key or MCP OAuth); null if unauthenticated.
  public @Nullable String tenantKey() {
    return getPrincipal().map(p -> p.tenantId().toString()).orElse(null);
  }

  /// Load the current User entity from Mongo by the principal's userId. Throws if missing.
  public User getUser() {
    var principal = requirePrincipal();
    return userRepository.findById(principal.userId()).orElseThrow();
  }

  /// Load the Tenant entity from Mongo. Throws if missing.
  public Tenant getTenant() {
    requirePrincipal();
    return tenantStore.get();
  }

  /// Extract the [PUPrincipal] from `authentication`, or `null` if there is none or it is not a [PUPrincipal].
  static @Nullable PUPrincipal getPrincipalFromAuthentication(@Nullable Authentication authentication) {
    if (authentication == null || authentication instanceof AnonymousAuthenticationToken) {
      return null;
    }

    return switch (authentication.getPrincipal()) {
      case PUPrincipal p -> p;
      case null, default -> {
        log.warn("Unexpected principal type: {}", authentication.getPrincipal());
        yield null;
      }
    };
  }
}
