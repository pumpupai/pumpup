package pumpup.infra.auth.clerk;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import pumpup.controlplane.contract.ClerkJwtSupport;

import static org.assertj.core.api.Assertions.*;

/// Verifies the Clerk claim decode: role + the `fea`/`o.per`/`o.fpm` permission matrix to authorities.
class ClerkJwtAuthoritiesConverterTest {

  private final ClerkJwtAuthoritiesConverter converter = new ClerkJwtAuthoritiesConverter();

  /// A signature-free JWT builder — only claims matter for this converter.
  private static Jwt.Builder jwt() {
    return Jwt.withTokenValue("token").header("alg", "none");
  }

  /// The resolved base authorities' string forms, for order-independent assertions.
  private Set<String> authorities(Jwt jwt) {
    var role = ClerkJwtSupport.requireRole(jwt);
    return converter.resolve(jwt, role).stream()
        .map(GrantedAuthority::getAuthority)
        .collect(Collectors.toSet());
  }

  /// Role and the per-feature permission matrix decode to authorities.
  @Test
  void decodesRoleAndPermissionMatrix() {
    // Clerk doc example: per=[manage,read], fea=[export,analytics], fpm=[3,2].
    // 3=0b11 → export grants manage+read; 2=0b10 → analytics grants read (bit read right-to-left).
    var jwt = jwt()
        .claim("o", Map.of("rol", "admin", "per", "manage,read", "fpm", "3,2"))
        .claim("fea", "o:export,o:analytics")
        .build();

    assertThat(authorities(jwt)).containsExactlyInAnyOrder(
        "ROLE_ADMIN",
        "org:export:manage", "org:export:read",
        "org:analytics:read");
  }

  /// A `fpm` array shorter than `fea` is untrustworthy positionally, so no `org:*` authority is derived.
  @Test
  void skipsPermissionsWhenFpmLengthMismatchesFea() {
    var jwt = jwt()
        .claim("o", Map.of("rol", "member", "per", "read,manage", "fpm", "3"))
        .claim("fea", "o:export,o:analytics")
        .build();

    assertThat(authorities(jwt)).containsExactly("ROLE_MEMBER");
  }

  /// A role claim outside the `Role` enum fails conversion rather than being silently dropped.
  @Test
  void rejectsUnknownRole() {
    var jwt = jwt().claim("o", Map.of("rol", "wizard")).build();
    assertThatThrownBy(() -> ClerkJwtSupport.requireRole(jwt)).isInstanceOf(InvalidBearerTokenException.class);
  }
}
