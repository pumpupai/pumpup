package pumpup.oss.auth;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import pumpup.common.auth.Role;
import pumpup.domain.auth.AuthService;
import pumpup.domain.auth.AuthTypes.AuthUser;
import pumpup.infra.auth.SpaUserPrincipal;
import pumpup.oss.config.OssProps;
import pumpup.oss.config.OssUsersProps;
import pumpup.oss.config.OssUsersProps.UserEntry;
import pumpup.oss.telemetry.OssTelemetryService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/// Unit tests for [PasswordUserHandler]: live `users.yaml` lookup, role demotion, and revoked-user rejection.
class PasswordUserHandlerTest {

  private static final OssProps OSS_PROPS = new OssProps(
      new OssProps.Storage("/tmp"),
      new OssProps.Auth("Acme", Duration.ofDays(7)),
      new OssProps.Notifications(null, null),
      new OssProps.Telemetry(false));

  private static Jwt jwtFor(@org.jspecify.annotations.Nullable String sub, String roleClaim) {
    var builder = Jwt.withTokenValue("tok")
        .header("alg", "HS256")
        .claim("role", roleClaim);
    if (sub != null)
      builder.subject(sub);
    return builder.build();
  }

  @Test
  void usesLiveRoleFromUsersStoreEvenWhenJwtHadOlderRole() {
    var store = new OssUsersStore(new OssUsersProps(List.of(
        new UserEntry("admin@acme.test", "$2a$10$h", Role.ADMIN, "Admin"),
        new UserEntry("bob@acme.test", "$2a$10$h", Role.MEMBER, "Bob"))));
    var authService = mock(AuthService.class);
    var telemetry = mock(OssTelemetryService.class);
    var userId = new ObjectId();
    var tenantId = new ObjectId();
    when(authService.findCreateAuthUser("bob@acme.test", PasswordUserHandler.DEFAULT_EXT_TENANT_ID, "Acme",
        "bob@acme.test", "Bob"))
        .thenReturn(new AuthUser(userId, tenantId, PasswordUserHandler.DEFAULT_EXT_TENANT_ID, ZoneOffset.UTC,
            Locale.US));

    var handler = new PasswordUserHandler(authService, store, OSS_PROPS, telemetry);
    var token = handler.convert(jwtFor("bob@acme.test", "ADMIN"));

    var principal = (SpaUserPrincipal) token.getPrincipal();
    assertThat(principal.role()).isEqualTo(Role.MEMBER);
    assertThat(principal.isAdmin()).isFalse();
    verify(telemetry).recordActiveUser(userId);
  }

  @Test
  void rejectsRevokedUserAndMissingSub() {
    var store = new OssUsersStore(new OssUsersProps(List.of(
        new UserEntry("admin@acme.test", "$2a$10$h", Role.ADMIN, "Admin"))));
    var handler = new PasswordUserHandler(mock(AuthService.class), store, OSS_PROPS, mock(OssTelemetryService.class));

    assertThatThrownBy(() -> handler.convert(jwtFor("removed@acme.test", "ADMIN")))
        .isInstanceOf(InvalidBearerTokenException.class);
    assertThatThrownBy(() -> handler.convert(jwtFor(null, "ADMIN")))
        .isInstanceOf(InvalidBearerTokenException.class);
  }
}
