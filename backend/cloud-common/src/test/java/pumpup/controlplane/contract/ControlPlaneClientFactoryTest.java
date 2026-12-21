package pumpup.controlplane.contract;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

import pumpup.controlplane.contract.ControlPlaneTypes.RecordTurnReq;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyReq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ControlPlaneClientFactoryTest {
  private static final String BASE_URL = "https://cloud.pumpup.test";
  private static final String TOKEN = "tenant-secret-token";

  private MockRestServiceServer server;
  private AtomicReference<String> currentToken;
  private ControlPlaneApi api;

  @BeforeEach
  void setUp() {
    var builder = RestClient.builder();
    server = MockRestServiceServer.bindTo(builder).build();
    currentToken = new AtomicReference<>(TOKEN);
    api = ControlPlaneClientFactory.create(builder, BASE_URL, currentToken::get);
  }

  @Test
  void getEntitlementsDeserializesResponseAndIgnoresUnknownFields() {
    var body = """
        {
          "plan": "PRO",
          "delinquent": false,
          "canStartRun": true,
          "netBalance": 42.5,
          "nextPlan": null,
          "nextPlanAt": null,
          "cardOnFile": true,
          "futureAdditiveField": "ignored"
        }
        """;
    server.expect(requestTo("%s/internal/tenant/entitlements".formatted(BASE_URL)))
        .andExpect(method(HttpMethod.GET))
        .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(TOKEN)))
        .andExpect(hasRequestId())
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    var resp = api.getEntitlements();

    assertThat(resp.plan()).isEqualTo("PRO");
    assertThat(resp.delinquent()).isFalse();
    assertThat(resp.canStartRun()).isTrue();
    assertThat(resp.netBalance()).isEqualTo(42.5);
    assertThat(resp.nextPlan()).isNull();
    assertThat(resp.nextPlanAt()).isNull();
    assertThat(resp.cardOnFile()).isTrue();
    server.verify();
  }

  @Test
  void recordTurnPostsExpectedPayloadAndAuthHeaders() {
    var ts = Instant.parse("2026-12-12T10:15:30Z");
    server.expect(requestTo("%s/internal/tenant/usage/turns".formatted(BASE_URL)))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(TOKEN)))
        .andExpect(hasRequestId())
        .andExpect(jsonPath("$.runId").value("run-1"))
        .andExpect(jsonPath("$.turn").value(3))
        .andExpect(jsonPath("$.model").value("gemini-2.5-pro"))
        .andExpect(jsonPath("$.provider").value("google"))
        .andExpect(jsonPath("$.inputTokens").value(1200))
        .andExpect(jsonPath("$.cachedInputTokens").value(300))
        .andExpect(jsonPath("$.outputTokens").value(450))
        .andExpect(jsonPath("$.agentId").value("agent-1"))
        .andExpect(jsonPath("$.projectId").value("proj-1"))
        .andExpect(jsonPath("$.timestamp").value("2026-12-12T10:15:30Z"))
        .andRespond(withStatus(HttpStatus.NO_CONTENT));

    api.recordTurn(new RecordTurnReq("run-1", 3, "gemini-2.5-pro", "google", 1200, 300, 450, "agent-1", "proj-1", ts));

    server.verify();
  }

  @Test
  void verifyApiKeyPostsTokenAndReturnsVerificationResult() {
    var body = """
        {
          "valid": true,
          "name": "ci-webhook",
          "scopes": ["triggers:write"]
        }
        """;
    server.expect(requestTo("%s/internal/tenant/auth/verify-api-key".formatted(BASE_URL)))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(TOKEN)))
        .andExpect(hasRequestId())
        .andExpect(jsonPath("$.token").value("ak_live_xyz"))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    var resp = api.verifyApiKey(new VerifyApiKeyReq("ak_live_xyz"));

    assertThat(resp.valid()).isTrue();
    assertThat(resp.name()).isEqualTo("ci-webhook");
    assertThat(resp.scopes()).containsExactly("triggers:write");
    server.verify();
  }

  @Test
  void propagatesUnauthorizedAndServerErrors() {
    server.expect(requestTo("%s/internal/tenant/entitlements".formatted(BASE_URL)))
        .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
    server.expect(requestTo("%s/internal/tenant/entitlements".formatted(BASE_URL)))
        .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

    assertThatThrownBy(api::getEntitlements).isInstanceOf(HttpClientErrorException.Unauthorized.class);
    assertThatThrownBy(api::getEntitlements).isInstanceOf(HttpServerErrorException.InternalServerError.class);
    server.verify();
  }

  @Test
  void readsFreshTokenFromSupplierOnEveryRequest() {
    server.expect(requestTo("%s/internal/tenant/auth/verify-api-key".formatted(BASE_URL)))
        .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(TOKEN)))
        .andRespond(withSuccess("{\"valid\":false,\"name\":null,\"scopes\":[]}", MediaType.APPLICATION_JSON));
    server.expect(requestTo("%s/internal/tenant/auth/verify-api-key".formatted(BASE_URL)))
        .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer rotated-jwt"))
        .andRespond(withSuccess("{\"valid\":false,\"name\":null,\"scopes\":[]}", MediaType.APPLICATION_JSON));

    api.verifyApiKey(new VerifyApiKeyReq("ak_1"));
    currentToken.set("rotated-jwt");
    api.verifyApiKey(new VerifyApiKeyReq("ak_2"));

    server.verify();
  }

  /// Asserts that `X-Request-Id` is present and parses as a UUID.
  private static RequestMatcher hasRequestId() {
    return request -> {
      var id = request.getHeaders().getFirst(ControlPlaneClientFactory.REQUEST_ID_HEADER);
      assertThat(id).isNotBlank();
      assertThat(UUID.fromString(id)).isNotNull();
    };
  }
}
