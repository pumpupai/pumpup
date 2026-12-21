package pumpup.io.rpc.dto;

import module java.base;

import org.bson.types.ObjectId;

import pumpup.common.auth.Feature;
import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;

/// `system.*` procedure DTOs — build info plus the caller's internal user/tenant ids, compiled into the FE's
/// generated RPC client by `jrpc-codegen`; the SPA identifies the analytics person off these (race-free vs the auth
/// provider's `externalId`).
public final class SystemDto {
  private SystemDto() {
  }

  /// Input for `system.info` — empty.
  public record InfoInput() {
  }

  /// Server build info + the caller's internal ids. `version` is the git short commit
  /// (from `git.properties`); `userId`/`tenantId` are hex on the wire; `email`/`name` are person props;
  /// `backendDomain` is the server's public origin — the FE derives the per-agent trigger URL from it;
  /// `role` is the caller's org role; `plan`/`features` are the caller's billing tier and what it entitles.
  public record Info(String version, ObjectId userId, ObjectId tenantId, String email, String name,
      String backendDomain, Role role, Plan plan, Set<Feature> features) {
  }

  /// Notification credentials (feed or Slack settings): the recipient id + signed user token the FE providers need.
  public record NotificationTokenResp(ObjectId userId, String userToken) {
  }

  /// The caller's hosted notification preference center link.
  public record PreferencesUrlResp(String url) {
  }
}
