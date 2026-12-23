package pumpup.infra.auth.sandbox;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import pumpup.Backend;
import pumpup.BaseIntegrationTest;
import pumpup.common.auth.Plan;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.SystemPrincipal;
import pumpup.infra.config.SandboxConnector;

import static org.junit.jupiter.api.Assertions.*;

/// The sandbox port serves only `/sandbox/**`, to a live sandbox token; the main port refuses `/sandbox/**`. Real
/// HTTP on both ports, against a test endpoint that echoes the token's run.
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SandboxAuthChainTest.PingController.class)
class SandboxAuthChainTest extends BaseIntegrationTest {

  @Autowired
  SandboxGrants grants;
  @Autowired
  SandboxConnector connector;
  @LocalServerPort
  int mainPort;

  /// Status codes come back as values, not exceptions.
  final RestClient http = RestClient.builder().defaultStatusHandler(HttpStatusCode::isError, (_, _) -> {
  }).build();
  SandboxPrincipal principal;

  @BeforeEach
  void mkPrincipal() {
    var tenant = mkTenant("org_sandbox", "Sandbox Org");
    var owner = new SystemPrincipal(tenant.id(), tenant.extId(), Plan.CLOUD);
    principal = new SandboxPrincipal(owner, new ObjectId(), new ObjectId(), new ObjectId());
  }

  @Test
  void aLiveTokenReachesTheSandboxSurfaceAsItsRun() {
    var token = grants.mint(principal);

    var resp = get(connector.port(), "/sandbox/ping", token);

    assertEquals(HttpStatus.OK, resp.getStatusCode());
    assertEquals(principal.runId().toHexString(), resp.getBody());
  }

  @Test
  void anUnknownTokenIs401() {
    assertEquals(HttpStatus.UNAUTHORIZED, get(connector.port(), "/sandbox/ping", "not-a-token").getStatusCode());
  }

  @Test
  void aRevokedTokenIs401() {
    var token = grants.mint(principal);
    grants.revoke(token);

    assertEquals(HttpStatus.UNAUTHORIZED, get(connector.port(), "/sandbox/ping", token).getStatusCode());
  }

  /// Even with a live token: the main port is the internet-facing one.
  @Test
  void theMainPortRefusesTheSandboxSurface() {
    var token = grants.mint(principal);

    assertEquals(HttpStatus.FORBIDDEN, get(mainPort, "/sandbox/ping", token).getStatusCode());
  }

  /// Even with a live token: the sandbox port serves nothing but the sandbox surface.
  @Test
  void theSandboxPortRefusesOtherPaths() {
    var token = grants.mint(principal);

    assertEquals(HttpStatus.FORBIDDEN, get(connector.port(), "/rpc/system.info", token).getStatusCode());
  }

  /// GET `path` on localhost:`port` with `token` as the bearer.
  private ResponseEntity<String> get(int port, String path, String token) {
    return http.get().uri("http://localhost:%d%s".formatted(port, path))
        .header("Authorization", "Bearer " + token)
        .retrieve().toEntity(String.class);
  }

  /// Echoes the calling token's run id.
  @RestController
  static class PingController {
    @GetMapping("/sandbox/ping")
    String ping() {
      return ((SandboxPrincipal) AuthUtils.getPrincipal()).runId().toHexString();
    }
  }
}
