package pumpup.domain.auth;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.domain.auth.AuthTypes.AuthUser;

import static org.junit.jupiter.api.Assertions.*;

/// The cached identity principals are built from: served from the cache until evicted on user delete.
class AuthServiceTest extends BaseIntegrationTest {

  @Autowired
  AuthService authService;

  /// A DB update is hidden behind the cache until `deleteUser` evicts the user's entry.
  @Test
  void deleteUserEvictsTheUsersCachedIdentity() {
    mkTenant("org_evict", "Evict Org");
    var user = userRepository.save(User.create("user_evict", "e@test.dev", "E User"));
    var initialZone = user.timezone();
    assertEquals(initialZone, findAuthUser().timezone());

    userRepository.updateById(user.id(), u -> u.withTimezone(ZoneId.of("America/New_York")));
    assertEquals(initialZone, findAuthUser().timezone(), "still cached");

    authService.deleteUser("user_evict");
    var recreated = findAuthUser();
    assertNotEquals(user.id(), recreated.userId());
  }

  /// Users missing from the org's member list are deleted; current members stay.
  @Test
  void deleteFormerMembersDeletesUsersWhoLeftTheOrg() {
    mkTenant("org_sync", "Sync Org");
    userRepository.save(User.create("user_stays", "s@test.dev", "Stays"));
    userRepository.save(User.create("user_left", "l@test.dev", "Left"));

    authService.deleteFormerMembers(Set.of("user_stays"));

    assertTrue(userRepository.findByExtId("user_stays").isPresent());
    assertTrue(userRepository.findByExtId("user_left").isEmpty());
  }

  /// The identity of the seeded user, as the SPA handler asks for it.
  private AuthUser findAuthUser() {
    return authService.findCreateAuthUser("user_evict", "org_evict", "Evict Org", "e@test.dev", "E User");
  }
}
