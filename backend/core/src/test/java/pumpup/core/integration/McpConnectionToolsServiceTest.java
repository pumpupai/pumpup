package pumpup.core.integration;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.ClientAuthorizationException;
import org.springframework.security.oauth2.client.ClientAuthorizationRequiredException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;

import static org.junit.jupiter.api.Assertions.*;

class McpConnectionToolsServiceTest {

  /// No grant or a refused refresh needs an admin, at any depth; any other refresh failure is the provider down.
  @Test
  void onlyAdminFixableFailuresNeedReauth() {
    var required = new RuntimeException(new ClientAuthorizationRequiredException("c1"));
    var refused = new ClientAuthorizationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT), "c1");
    var down = new ClientAuthorizationException(new OAuth2Error("invalid_token_response"), "c1");

    assertTrue(McpConnectionToolsService.findAuthorizationFailure(required).isPresent());
    assertTrue(McpConnectionToolsService.findAuthorizationFailure(refused).isPresent());
    assertTrue(McpConnectionToolsService.findAuthorizationFailure(down).isEmpty());
    assertTrue(McpConnectionToolsService.findAuthorizationFailure(new IOException("reset")).isEmpty());
  }
}
