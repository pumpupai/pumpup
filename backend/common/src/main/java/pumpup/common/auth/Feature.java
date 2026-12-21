package pumpup.common.auth;

/// Gated product feature, entitled by tier via [Plan#features].
public enum Feature {
  // TODO: placeholders until a real gated feature lands
  EXPORT("export", Plan.PRO),
  ANALYTICS("analytics", Plan.PRO),
  AUDIT_LOG("audit_log", Plan.MAX);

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
