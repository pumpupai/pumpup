package pumpup.controlplane.contract;

import module java.base;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import pumpup.common.auth.Role;

/// Shared Clerk session JWT decoding and claim validation for tenant pods and the Control Plane.
public final class ClerkJwtSupport {

  public static final String AZP_CLAIM = "azp";
  public static final String STS_CLAIM = "sts";

  private ClerkJwtSupport() {
  }

  /// Builds a Clerk JWKS decoder (`typ: JWT`, lazy fetch) pinned to `issuer`.
  public static JwtDecoder mkJwtDecoder(String jwkSetUri, String issuer) {
    var decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(List.of(
        new JwtTypeValidator("JWT"), new JwtIssuerValidator(issuer))));
    return decoder;
  }

  /// Validates required claims, `azp` against `allowedOrigins`, and `sts == "active"`; throws 401 on failure.
  public static void validateSessionClaims(Jwt jwt, Collection<String> allowedOrigins, List<String> requiredClaims) {
    // ensure all required claims exist
    for (var claim : requiredClaims) {
      if (!jwt.hasClaim(claim)) {
        throw new InvalidBearerTokenException("JWT with no %s provided".formatted(claim));
      }
    }

    // audience / origin check
    var azp = jwt.getClaimAsString(AZP_CLAIM);
    if (azp == null || !allowedOrigins.contains(azp)) {
      throw new InvalidBearerTokenException("JWT with incorrect azp");
    }

    // active org session check
    if (!"active".equals(jwt.getClaimAsString(STS_CLAIM))) {
      throw new InvalidBearerTokenException("JWT with no active org yet");
    }
  }

  /// Reads string entry `key` from the Clerk `o` org-claim map, or null if absent.
  public static @Nullable String readOrgClaim(Jwt jwt, String key) {
    var org = jwt.getClaimAsMap("o");
    return org != null ? (String) org.get(key) : null;
  }

  /// Reads required `o.id` Clerk org id, throwing 401 if missing or blank.
  public static String requireOrgId(Jwt jwt) {
    var orgId = readOrgClaim(jwt, "id");
    if (orgId == null || orgId.isBlank()) {
      throw new InvalidBearerTokenException("JWT missing o.id claim");
    }
    return orgId;
  }

  /// Reads required `o.rol` Clerk org role, throwing 401 if unknown or missing.
  public static Role requireRole(Jwt jwt) {
    var rol = readOrgClaim(jwt, "rol");
    return Role.fromName(rol)
        .orElseThrow(() -> new InvalidBearerTokenException("Unknown or missing Clerk role: %s".formatted(rol)));
  }
}
