package pumpup.infra.auth.clerk;

import module java.base;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import pumpup.controlplane.contract.ClerkJwtSupport;
import pumpup.common.auth.Role;

/// Decodes Clerk session JWT claims into the SPA principal's `ROLE_‹role›` and `org:‹feature›:‹verb›`
/// authorities. `plan:`/`feature:` authorities are the principal's own (`PUPrincipal`), from the tenant's plan.
/// We're always org-scoped, so the `o:` prefix on `fea` entries is dropped.
@Slf4j
public class ClerkJwtAuthoritiesConverter {

  /// The authority of `role` plus the decoded permission-matrix claims.
  Collection<GrantedAuthority> resolve(Jwt jwt, Role role) {
    var authorities = new ArrayList<GrantedAuthority>();
    authorities.add(new SimpleGrantedAuthority(role.authority()));
    mkOrgPermissions(jwt, readFeatureSlugs(jwt)).forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));

    return authorities;
  }

  /// Reconstructs Clerk-native `org:‹feature›:‹verb›` permission strings from the
  /// `fea` / `o.per` / `o.fpm` matrix. `o.fpm[i]` is a bitmask over `o.per` for `fea[i]`.
  private List<String> mkOrgPermissions(Jwt jwt, List<String> features) {
    var verbs = parseCsv(ClerkJwtSupport.readOrgClaim(jwt, "per"));
    var fpm = parseCsv(ClerkJwtSupport.readOrgClaim(jwt, "fpm"));
    if (features.isEmpty() || verbs.isEmpty() || fpm.size() != features.size())
      return List.of();

    var perms = new ArrayList<String>();
    for (var i = 0; i < features.size(); i++) {
      var mask = parseMask(fpm.get(i));
      for (var j = 0; j < verbs.size(); j++) {
        if ((mask & (1L << j)) != 0)
          perms.add("org:%s:%s".formatted(features.get(i), verbs.get(j)));
      }
    }
    return perms;
  }

  /// The `fea` feature slugs, scope prefix stripped, in claim order.
  private static List<String> readFeatureSlugs(Jwt jwt) {
    return parseCsv(jwt.getClaimAsString("fea")).stream()
        .map(ClerkJwtAuthoritiesConverter::mkSlug)
        .toList();
  }

  /// Right-hand side of a Clerk scoped entry `‹scope›:‹slug›` (always `o:` for us).
  private static String mkSlug(String entry) {
    return entry.substring(entry.indexOf(':') + 1);
  }

  /// Split a comma-separated claim, trimming and dropping blanks. Null/blank → empty.
  private static List<String> parseCsv(@Nullable String claim) {
    if (claim == null || claim.isBlank())
      return List.of();
    return Arrays.stream(claim.split(","))
        .map(String::trim)
        .filter(s -> !s.isEmpty())
        .toList();
  }

  /// Parse one `o.fpm` mask entry; malformed input yields no permissions rather than failing auth.
  private static long parseMask(String s) {
    try {
      return Long.parseLong(s.trim());
    } catch (NumberFormatException e) {
      return 0L;
    }
  }
}
