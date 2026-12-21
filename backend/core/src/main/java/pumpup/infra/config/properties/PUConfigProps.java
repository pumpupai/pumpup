package pumpup.infra.config.properties;

import module java.base;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/// Core app config (`app.core`) — SPA origins, local paths, and the per-worktree dev slot.
///
/// @param appDomains SPA origin allow-list — drives CORS and the JWT `azp` check.
/// @param backendDomain This backend's own public origin (the SPA is served from it too).
/// @param ngrokDomain Alternate public origin via an ngrok tunnel; blank when unset.
/// @param dataPath Local filesystem root for app state (the embedded store, …).
/// @param springSecurityDebugEnabled Turns on Spring Security's filter-chain debug logging; dev-only.
/// @param slot Per-worktree dev slot (`PU_SLOT`) — scopes the Mongo DB name so worktrees don't collide.
/// @param testFork Surefire fork number (0 outside a forked run) — scopes the test DB so forks don't collide.
/// @param allowedPrivateHosts Internal hosts permitted for server-side fetches (exact host, `*.suffix`, or `*`).
@ConfigurationProperties(prefix = "app.core")
@Validated
public record PUConfigProps(
    @NotEmpty List<String> appDomains,
    @NotNull String backendDomain,
    String ngrokDomain,
    @NotNull String dataPath,
    Boolean springSecurityDebugEnabled,
    int slot,
    int testFork,
    @NotNull List<String> allowedPrivateHosts) {
}
