package pumpup.io.rpc;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.info.GitProperties;
import org.springframework.stereotype.Service;

import pumpup.common.auth.Role;
import pumpup.external.NotificationService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.RequiresRole;
import pumpup.infra.config.components.EnvService;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.SystemDto.*;
import com.pumpup.jrpc.api.AuthContext;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `system.*` — server build info plus the caller's internal user/tenant ids, fetched once at
/// SPA boot (the FE identifies the analytics person off them).
@Service
@RpcEndpoint(prefix = "system", surface = "spa")
@RequiredArgsConstructor
public class SystemEndpoint implements RpcBean {
  private final GitProperties git;
  private final EnvService envService;
  private final NotificationService notificationService;

  /// `system.info` — server version (short commit, falling back to `git describe` then `"dev"`), the
  /// caller's ids, plan + features, and the public API origin (ngrok when configured). Query, no role gate.
  @Query
  public Info info(InfoInput in, AuthContext auth) {
    // short commit id, falling back to `git describe` then a literal "dev" tag
    var version = git.getShortCommitId();
    if (version == null)
      version = git.get("describe");
    if (version == null)
      version = "dev";
    var principal = AuthUtils.getPrincipal();
    var plan = principal.plan();
    var role = principal.isAdmin() ? Role.ADMIN : Role.MEMBER;
    return new Info(version, principal.userId(), principal.tenantId(), auth.email(), auth.name(),
        envService.getServerDomain(), role, plan, plan.features());
  }

  /// `system.notificationToken` — the caller's notification feed credentials for the SPA (server-minted user token).
  /// Query, no role gate.
  @Query
  public NotificationTokenResp notificationToken(Unit in) {
    var userId = AuthUtils.getPrincipal().userId();
    var token = notificationService.issueUserToken(userId);
    return new NotificationTokenResp(userId, token);
  }

  /// `system.slackToken` — a notification token to connect or disconnect the org's Slack workspace. Query,
  /// admin-gated.
  @Query
  @RequiresRole(Role.ADMIN)
  public NotificationTokenResp slackToken(Unit in) {
    var principal = AuthUtils.getPrincipal();
    var token = notificationService.issueSlackToken(principal.userId(), principal.tenantId());
    return new NotificationTokenResp(principal.userId(), token);
  }

  /// `system.notificationPreferencesUrl` — the caller's hosted notification preference center link. Query, no role
  /// gate.
  @Query
  public PreferencesUrlResp notificationPreferencesUrl(Unit in) {
    var userId = AuthUtils.getPrincipal().userId();
    var url = notificationService.mkPreferencesUrl(userId);
    return new PreferencesUrlResp(url);
  }
}
