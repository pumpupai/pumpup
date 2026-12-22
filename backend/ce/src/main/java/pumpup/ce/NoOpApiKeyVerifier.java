package pumpup.ce;

import module java.base;

import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.stereotype.Component;

import pumpup.infra.auth.ApiKeyVerifier;
import pumpup.infra.auth.ApiKeyPrincipal;

/// TODO(phase-2): CE drops org API keys initially; add local API key verification here if needed later.
@Component
public class NoOpApiKeyVerifier implements ApiKeyVerifier {

  @Override
  public OAuth2AuthenticatedPrincipal introspect(String token) {
    throw new BadOpaqueTokenException("API keys are not enabled in Community Edition mode");
  }

  @Override
  public Optional<ApiKeyPrincipal> findPrincipal(String token) {
    return Optional.empty();
  }
}
