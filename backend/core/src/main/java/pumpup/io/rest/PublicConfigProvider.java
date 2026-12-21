package pumpup.io.rest;

import module java.base;

/// Supplies the runtime configuration served at `GET /public/config.json` before the SPA authenticates.
public interface PublicConfigProvider {

  /// Returns the current public runtime config for this deployment target.
  PublicConfig get();

  /// Runtime config payload read by the SPA at boot.
  ///
  /// @param target `"cloud"` or `"oss"`
  /// @param features feature flags for optional integrations
  record PublicConfig(String target, Features features) {
  }

  /// Feature flags toggling optional integrations in the SPA.
  ///
  /// @param billing Billing portal links and credit banners
  /// @param notifications In-app notification feed, Slack delivery settings and preference center
  /// @param push Browser push notifications
  record Features(boolean billing, boolean notifications, boolean push) {
  }
}
