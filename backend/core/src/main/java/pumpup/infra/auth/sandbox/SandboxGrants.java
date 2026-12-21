package pumpup.infra.auth.sandbox;

import module java.base;

import org.springframework.security.crypto.keygen.Base64StringKeyGenerator;
import org.springframework.security.crypto.keygen.StringKeyGenerator;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;
import org.springframework.stereotype.Component;

/// The live sandbox tokens, one per running `Bash` container, and their [OpaqueTokenIntrospector] for the
/// `/sandbox/**` chain. In memory: a token lives only while its call runs.
@Component
public class SandboxGrants implements OpaqueTokenIntrospector {

  /// 256 random bits, base64url.
  private final StringKeyGenerator tokens = new Base64StringKeyGenerator(Base64.getUrlEncoder().withoutPadding(), 32);
  private final Map<String, SandboxPrincipal> grants = new ConcurrentHashMap<>();

  /// A new token for `principal`, valid until [#revoke].
  public String mint(SandboxPrincipal principal) {
    var token = tokens.generateKey();
    grants.put(token, principal);
    return token;
  }

  public void revoke(String token) {
    grants.remove(token);
  }

  /// The principal of a live token, or a failed token.
  @Override
  public OAuth2AuthenticatedPrincipal introspect(String token) {
    var principal = grants.get(token);
    if (principal == null)
      throw new BadOpaqueTokenException("Unknown or expired sandbox token");
    return principal;
  }
}
