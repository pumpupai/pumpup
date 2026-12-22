package pumpup.ce.auth;

import module java.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import pumpup.common.auth.Role;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.ce.config.CeProps;
import pumpup.ce.config.CeUsersProps.UserEntry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Unit tests for [CeJwtService]: persistent key creation, restart reuse, round-trip claims, and expiry.
class CeJwtServiceTest {

  @TempDir
  Path tempDir;

  private CeJwtService mkService(Duration ttl, Clock clock) {
    var ceProps = new CeProps(
        new CeProps.Storage("/tmp"),
        new CeProps.Auth("Acme", ttl),
        new CeProps.Notifications(null, null),
        new CeProps.Telemetry(false));
    var configProps = new PUConfigProps(List.of("http://localhost:8080"), "http://localhost:8080", "",
        tempDir.toString(), false, 0, 0, List.of());
    return new CeJwtService(ceProps, configProps, clock);
  }

  @Test
  void persistsKeyAcrossInstancesAndRoundTripsClaims() throws IOException {
    var baseTime = Instant.parse("2026-01-01T00:00:00Z");
    var clock = Clock.fixed(baseTime, ZoneOffset.UTC);
    var first = mkService(Duration.ofDays(7), clock);
    var keyFile = tempDir.resolve(CeJwtService.KEY_FILE);
    assertThat(keyFile).exists().isRegularFile();
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(keyFile))).isEqualTo("rw-------");

    var user = new UserEntry("alice@acme.test", "$2a$10$hash", Role.ADMIN, "Alice");
    var token = first.issueToken(user);

    // Second instance loads the persisted key and verifies the token issued by the first
    var second = mkService(Duration.ofDays(7), clock);
    var jwt = second.jwtDecoder().decode(token);
    assertThat(jwt.getSubject()).isEqualTo("alice@acme.test");
    assertThat(jwt.getClaimAsString("email")).isEqualTo("alice@acme.test");
    assertThat(jwt.getClaimAsString("name")).isEqualTo("Alice");
    assertThat(jwt.getClaimAsString("role")).isEqualTo("ADMIN");
    assertThat(jwt.getExpiresAt()).isEqualTo(baseTime.plus(Duration.ofDays(7)));

    // Expired token is rejected
    var expiredClock = Clock.fixed(baseTime.plus(Duration.ofDays(8)), ZoneOffset.UTC);
    var afterExpiry = mkService(Duration.ofDays(7), expiredClock);
    assertThatThrownBy(() -> afterExpiry.jwtDecoder().decode(token))
        .isInstanceOf(JwtValidationException.class);
  }

  @Test
  void rejectsCorruptKeyFileLength() throws IOException {
    Files.write(tempDir.resolve(CeJwtService.KEY_FILE), new byte[] { 1, 2, 3 });
    assertThatThrownBy(() -> mkService(Duration.ofDays(7), Clock.systemUTC()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("32 bytes");
  }
}
