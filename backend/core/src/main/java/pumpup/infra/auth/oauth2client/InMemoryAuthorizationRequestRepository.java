package pumpup.infra.auth.oauth2client;

import module java.base;
import org.jspecify.annotations.Nullable;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Component;

/// Pending consents keyed by OAuth `state`: the RPC that starts a consent saves here, Spring's callback filter
/// loads and removes. In memory (one JVM); an abandoned consent expires with the cache.
@Component
public class InMemoryAuthorizationRequestRepository
    implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

  private final Cache<String, OAuth2AuthorizationRequest> byState = Caffeine.newBuilder()
      .expireAfterWrite(Duration.ofMinutes(10))
      .build();

  @Override
  public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest, HttpServletRequest request,
      HttpServletResponse response) {
    byState.put(Objects.requireNonNull(authorizationRequest.getState()), authorizationRequest);
  }

  // Spring only calls these once it has seen a `state` parameter on the callback

  @Override
  public @Nullable OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
    return byState.getIfPresent(request.getParameter(OAuth2ParameterNames.STATE));
  }

  @Override
  public @Nullable OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
      HttpServletResponse response) {
    return byState.asMap().remove(request.getParameter(OAuth2ParameterNames.STATE));
  }
}
