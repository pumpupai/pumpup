package pumpup.common.auth;

/// Gated product feature, entitled by tier via [Plan#features].
public enum Feature {
  // TODO: placeholders until a real gated feature lands
  EXPORT("export", Plan.CLOUD),
  ANALYTICS("analytics", Plan.CLOUD),
  AUDIT_LOG("audit_log", Plan.ENTERPRISE);

  private final String slug;
  private final Plan minPlan;

  Feature(String slug, Plan minPlan) {
    this.slug = slug;
    this.minPlan = minPlan;
  }

  public String slug() {
    return slug;
  }

  public Plan minPlan() {
    return minPlan;
  }

  /// Spring Security authority form — matched by `hasAuthority('feature:‹slug›')`.
  public String authority() {
    return "feature:" + slug;
  }
}
