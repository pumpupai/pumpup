package pumpup.domain.auth;

import org.junit.jupiter.api.Test;

import pumpup.common.auth.Feature;
import pumpup.common.auth.Plan;
import pumpup.common.auth.Role;

import static org.assertj.core.api.Assertions.*;

/// Plan features and role-name mapping for the auth enums.
class AuthEnumsTest {

  /// Features are cumulative by tier: Community has none, Cloud has Export and Analytics, Enterprise has all.
  @Test
  void plan_featuresAreCumulative() {
    assertThat(Plan.COMMUNITY.features()).isEmpty();
    assertThat(Plan.CLOUD.features()).containsExactlyInAnyOrder(Feature.EXPORT, Feature.ANALYTICS);
    assertThat(Plan.ENTERPRISE.features()).containsExactlyInAnyOrder(Feature.values());
  }

  /// Role names match case-insensitively; a slug outside the enum, like the old `developer`, maps to nothing.
  @Test
  void role_mapsNameCaseInsensitively() {
    assertThat(Role.fromName("member")).contains(Role.MEMBER);
    assertThat(Role.fromName("ADMIN")).contains(Role.ADMIN);
    assertThat(Role.fromName("developer")).isEmpty();
  }
}
