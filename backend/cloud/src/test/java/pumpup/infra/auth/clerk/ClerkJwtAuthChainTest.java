package pumpup.infra.auth.clerk;

import module java.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import pumpup.BaseIntegrationTest;
import pumpup.domain.auth.User;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.infra.config.thirdparty.ControlPlaneProps;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// A bad/stale Clerk JWT on the SPA chain must return 401, not an unhandled 500 (pumpupai/monorepo#63): the
/// [SpaUserHandler] claim checks throw a Spring Security `AuthenticationException`. A valid one resolves its
/// identity from our DB (no env-specific claims), cached by subject — each test uses its own subject.
/// Drives the real filter chain with a stubbed [JwtDecoder] so we control the claims post-signature;
/// issuer/typ live in the real decoder, so they're out of reach.
@AutoConfigureMockMvc
@Import(ClerkJwtAuthChainTest.MockJwtDecoderConfig.class)
class ClerkJwtAuthChainTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;
  @Autowired
  ControlPlaneProps controlPlaneProps;

  /// Each bad-token case is keyed by its bearer string (see [MockJwtDecoderConfig]) and must 401.
  @ParameterizedTest
  @ValueSource(strings = { "missing-o", "bad-azp", "inactive-sts", "bad-role" })
  void rejectsBadTokenWith401(String token) throws Exception {
    mvc.perform(get("/rpc/system.info").header("Authorization", "Bearer " + token))
        .andExpect(status().isUnauthorized());
  }

  /// The counterpart: a valid token for a user we have never seen reaches the endpoint, and the sign-in
  /// created the user and tenant locally — billing lives on the Control Plane.
  @Test
  void firstSignInCreatesUserAndTenant() throws Exception {
    mkGet("first-sign-in").andExpect(status().isOk());

    var user = userRepository.findByExtId("user_first").orElseThrow();
    assertEquals(controlPlaneProps.clerkOrgId(), tenantStore.get().extId());
  }

  /// A user is pinned to the tenant they signed up in; a token for another org must not act on it.
  @Test
  void rejectsTokenForAnotherOrgWith401() throws Exception {
    var tenant = mkTenant("org_pinned", "Pinned Org");
    userRepository.save(User.create("user_pinned", "user@example.com", "Test User"));

    mkGet("wrong-org").andExpect(status().isUnauthorized());
  }

  /// `system.info` with the given stub bearer.
  private ResultActions mkGet(String token) throws Exception {
    return mvc.perform(get("/rpc/system.info").param("input", "{}").header("Authorization", "Bearer " + token));
  }

  /// Stub decoder: maps a bearer string to a pre-built [Jwt] with signature-valid but claim-invalid
  /// content, so validation (not signature) is what rejects it.
  @TestConfiguration
  static class MockJwtDecoderConfig {

    /// Builds one crafted [Jwt] per bad-token case, using live config for the issuer + a valid azp.
    @Bean
    @Primary
    JwtDecoder mockJwtDecoder(PUConfigProps props, ControlPlaneProps cpProps,
        @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
      var goodAzp = props.appDomains().getFirst();
      var orgId = cpProps.clerkOrgId();
      var org = Map.<String, Object> of("id", orgId, "rol", "admin");
      var tokens = Map.of(
          "missing-o", base(issuer).claim("azp", goodAzp).build(),
          "bad-azp", base(issuer).claim("o", org).claim("azp", "https://not-an-app-domain.example").build(),
          "inactive-sts", base(issuer).claim("o", org).claim("azp", goodAzp).claim("sts", "pending").build(),
          "bad-role", base(issuer).claim("o", Map.of("id", orgId, "rol", "wizard")).claim("azp", goodAzp).build(),
          "first-sign-in", mkValidToken(issuer, goodAzp, "user_first", orgId),
          "wrong-org", mkValidToken(issuer, goodAzp, "user_pinned", "org_other"));
      return token -> Optional.ofNullable(tokens.get(token))
          .orElseThrow(() -> new BadJwtException("unknown test token"));
    }

    /// A wholly valid token for `sub` in `orgId`: Clerk-native claims only, none of our ids.
    private static Jwt mkValidToken(String issuer, String azp, String sub, String orgId) {
      var org = Map.<String, Object> of("id", orgId, "rol", "admin");
      return base(issuer).claim("o", org).claim("azp", azp).subject(sub).build();
    }

    /// A JWT with the common valid claims (active org, email, name) at the given issuer.
    private static Jwt.Builder base(String issuer) {
      return Jwt.withTokenValue("stub").header("alg", "none")
          .claim("iss", issuer)
          .claim("sts", "active")
          .claim("email", "user@example.com")
          .claim("fn", "Test User");
    }
  }
}
