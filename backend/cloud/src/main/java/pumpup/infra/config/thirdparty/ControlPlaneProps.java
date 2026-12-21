package pumpup.infra.config.thirdparty;

import module java.base;

import org.springframework.boot.context.properties.ConfigurationProperties;

/// Static Control Plane & pod provisioning config (`app.control-plane`), set once per tenant pod.
///
/// @param baseUrl Control Plane base URL (e.g. `https://cloud.pumpup.com` or `http://localhost:8180`).
/// @param tokenFile Path to the rotating bearer token file (K8s projected ServiceAccount JWT).
/// @param clerkOrgId Clerk organization id (`org_*`) owned by this single-tenant pod.
@ConfigurationProperties(prefix = "app.control-plane")
public record ControlPlaneProps(
    String baseUrl,
    Path tokenFile,
    String clerkOrgId) {

  /// Hosted billing portal URL on the Control Plane (`<baseUrl>/billing`).
  public String billingPortalUrl() {
    return "%s/billing".formatted(baseUrl);
  }
}
