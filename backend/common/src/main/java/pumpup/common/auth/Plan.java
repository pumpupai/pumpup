package pumpup.common.auth;

import module java.base;

/// Billing tier, ordered. Shared across backend modules and the Control Plane.
public enum Plan {
  COMMUNITY("community"),
  CLOUD("cloud"),
  ENTERPRISE("enterprise");

  private final String slug;

  Plan(String slug) {
    this.slug = slug;
  }

  public String slug() {
    return slug;
  }

  /// Spring Security authority form — matched by `hasAuthority('plan:‹slug›')`.
  public String authority() {
    return "plan:" + slug;
  }

  /// Features this tier entitles — cumulative, so a higher tier has every lower tier's.
  public Set<Feature> features() {
    return Arrays.stream(Feature.values())
        .filter(f -> f.minPlan().compareTo(this) <= 0)
        .collect(Collectors.toUnmodifiableSet());
  }
}
