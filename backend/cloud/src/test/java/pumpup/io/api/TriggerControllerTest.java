package pumpup.io.api;

import module java.base;

import com.jayway.jsonpath.JsonPath;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import pumpup.BaseIntegrationTest;
import pumpup.domain.auth.Tenant;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyReq;
import pumpup.controlplane.contract.ControlPlaneTypes.VerifyApiKeyResp;
import pumpup.domain.project.WebhookAuth;
import pumpup.domain.project.WebhookAuth.Encoding;
import pumpup.infra.auth.AuthUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// The agent webhook URL in each mode: the token gate, the mode's check, the open JSON body as the run's input data,
/// and dedupe on the mode's event id. Replay against the unique index is `ScheduleFireTest`'s.
@AutoConfigureMockMvc
class TriggerControllerTest extends BaseIntegrationTest {

  static final String WHSEC = "whsec_MfKQ9r8GKYqrTwjUPD8ILPZIo2LaLaSw";

  @Autowired
  MockMvc mvc;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @Autowired
  RunRepository runRepository;
  @Autowired
  Clock clock;

  private Tenant tenant;
  private Agent agent;

  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    var created = agentRepository.insert(Agent.create(new ObjectId(), "Claims"));
    agent = agentService.setWebhookEnabled(created.id(), true);
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("key_good")))
        .thenReturn(new VerifyApiKeyResp(true, "test-key", List.of()));
  }

  /// Switch the agent's webhook to `auth`; while the test thread still has its principal.
  private void setMode(WebhookAuth auth) {
    agent = agentService.setWebhookAuth(agent.id(), auth);
  }

  /// A JSON POST to the agent's webhook URL.
  private MockHttpServletRequestBuilder mkTrigger(String body) {
    return post("/api/webhooks/trigger/{agentId}/{token}", agent.id().toHexString(), agent.webhookToken().toString())
        .contentType(MediaType.APPLICATION_JSON).content(body);
  }

  /// Send as a third party would: with no principal, which MockMvc would otherwise copy from the test thread.
  private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
    AuthUtils.dropAuth();
    return mvc.perform(request);
  }

  /// The run a 201 created.
  private Run readRun(ResultActions created) throws Exception {
    var body = created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    return runRepository.findByIdThrow(new ObjectId(JsonPath.<String> read(body, "$.id")));
  }

  /// HMAC-SHA256 of `body` under `key`, independent of production code.
  private static byte[] mkHmac(byte[] key, String body) throws Exception {
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
  }

  /// A Standard Webhooks `v1,` signature of `body`.
  private static String mkStandardSignature(String id, long timestamp, String body) throws Exception {
    var key = Base64.getDecoder().decode(WHSEC.substring("whsec_".length()));
    var signed = mkHmac(key, "%s.%d.%s".formatted(id, timestamp, body));
    return "v1,%s".formatted(Base64.getEncoder().encodeToString(signed));
  }

  /* API key ****************************************************************/

  /// The body, whatever its shape, is the run's input data; the run is named by the receipt time and the
  /// `Idempotency-Key` lands on its origin.
  @Test
  void apiKeyBodyIsTheInputData() throws Exception {
    var request = mkTrigger("{\"claim\":{\"id\":\"C-1\"},\"text\":\"Pay in full\"}")
        .header("Authorization", "Bearer key_good").header("Idempotency-Key", "k1");
    var run = readRun(send(request));

    assertEquals("C-1", run.input().data().getEmbedded(List.of("claim", "id"), String.class));
    assertEquals("Pay in full", run.input().data().get("text"), "no envelope: `text` is just a field");
    assertEquals("", run.input().text());
    assertEquals("Claims · 2024-01-15 10:00 UTC", run.name());
    assertEquals(new Origin.WebhookOrigin("k1"), run.origin());
  }

  /// No key, a key Clerk rejects, and another org's key are each a 401.
  @Test
  void apiKeyMissingRejectedOrForeignIs401() throws Exception {
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("key_bad")))
        .thenReturn(new VerifyApiKeyResp(false, null, List.of()));
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("key_foreign")))
        .thenReturn(new VerifyApiKeyResp(false, null, List.of()));

    send(mkTrigger("{}")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthorized"));
    send(mkTrigger("{}").header("Authorization", "Bearer key_bad")).andExpect(status().isUnauthorized());
    send(mkTrigger("{}").header("Authorization", "Bearer key_foreign")).andExpect(status().isUnauthorized());
    assertTrue(runRepository.findAll().isEmpty());
  }

  /// While Clerk fails the caller gets a 500; the same key works on the next call, once Clerk answers.
  @Test
  void clerkFailureIs500AndIsNotCached() throws Exception {
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("key_outage")))
        .thenThrow(new IllegalStateException("control plane down"))
        .thenReturn(new VerifyApiKeyResp(true, "test-key", List.of()));
    var request = mkTrigger("{}").header("Authorization", "Bearer key_outage");

    send(request).andExpect(status().isInternalServerError());
    send(request).andExpect(status().isCreated());
  }

  /* URL and body ***********************************************************/

  /// A wrong token is a 404, and one that is not a UUID a 400.
  @Test
  void wrongTokenIs404() throws Exception {
    var wrong = post("/api/webhooks/trigger/{agentId}/{token}", agent.id().toHexString(), UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON).content("{}").header("Authorization", "Bearer key_good");
    send(wrong).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("not_found"));
    var malformed = post("/api/webhooks/trigger/{agentId}/{token}", agent.id().toHexString(), "not-a-uuid")
        .contentType(MediaType.APPLICATION_JSON).content("{}");
    send(malformed).andExpect(status().isBadRequest());
  }

  /// Off drops the URL: its old token is a 404, and on again gives a new one.
  @Test
  void webhookOffIs404() throws Exception {
    // its own key: the key cache outlives the per-test tenant
    when(controlPlaneApi.verifyApiKey(new VerifyApiKeyReq("key_off")))
        .thenReturn(new VerifyApiKeyResp(true, "test-key", List.of()));
    var old = mkTrigger("{}").header("Authorization", "Bearer key_off");
    agent = agentService.setWebhookEnabled(agent.id(), false);
    send(old).andExpect(status().isNotFound());

    setAgentAuth(tenant);
    agent = agentService.setWebhookEnabled(agent.id(), true);
    send(old).andExpect(status().isNotFound());
    send(mkTrigger("{}").header("Authorization", "Bearer key_off")).andExpect(status().isCreated());
  }

  /// A body that is not a JSON object is a 400, and no run.
  @Test
  void nonObjectBodyIs400() throws Exception {
    setMode(new WebhookAuth.Open(null));
    send(mkTrigger("[1,2]")).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("validation_failed"));
    send(mkTrigger("null")).andExpect(status().isBadRequest());
    assertTrue(runRepository.findAll().isEmpty());
  }

  /// PostHog's default `user_create` body, `$` keys and all, lands in the run's input data as sent.
  @Test
  void posthogBodyRoundTrips() throws Exception {
    setMode(new WebhookAuth.Open(null));
    var body = """
        {"event": {"uuid": "01941c7e-0000-0000-0000-000000000001", "event": "user_create",
          "distinct_id": "user_123", "timestamp": "2024-01-15T09:59:58Z",
          "properties": {"$current_url": "https://app.example.com/signup", "$browser": "Chrome",
            "$set": {"email": "ada@example.com"}}},
         "person": {"id": "01941c7e-0000-0000-0000-000000000002", "name": "ada@example.com",
          "properties": {"email": "ada@example.com", "$initial_referrer": "$direct"}}}""";
    var run = readRun(send(mkTrigger(body)));

    var data = run.input().data();
    assertEquals("user_123", data.getEmbedded(List.of("event", "distinct_id"), String.class));
    assertEquals("https://app.example.com/signup",
        data.getEmbedded(List.of("event", "properties", "$current_url"), String.class));
    assertEquals("ada@example.com", data.getEmbedded(List.of("event", "properties", "$set", "email"), String.class));
    assertEquals("ada@example.com", data.getEmbedded(List.of("person", "properties", "email"), String.class));
  }

  /// A `null` value, at the top or nested, is kept as sent: senders like HeyReach send every empty field as one.
  @Test
  void nullValuesAreKept() throws Exception {
    setMode(new WebhookAuth.Open(null));
    var body = """
        {"lead": {"firstName": "Ana", "companyName": null, "tags": [null, "warm"]}, "campaignId": null}""";
    var run = readRun(send(mkTrigger(body)));

    var data = run.input().data();
    assertEquals("Ana", data.getEmbedded(List.of("lead", "firstName"), String.class));
    assertTrue(data.containsKey("campaignId"));
    assertNull(data.get("campaignId"));
    assertNull(data.getEmbedded(List.of("lead", "companyName"), String.class));
    assertEquals(Arrays.asList(null, "warm"), data.getEmbedded(List.of("lead", "tags"), List.class));
  }

  /* No key *****************************************************************/

  /// No key needed; the owner's event id header dedupes a redelivery onto the run it already created.
  @Test
  void openModeDedupesOnTheEventIdHeader() throws Exception {
    setMode(new WebhookAuth.Open("X-GitHub-Delivery"));
    var first = readRun(send(mkTrigger("{\"action\":\"opened\"}").header("X-GitHub-Delivery", "d-1")));
    var replay = readRun(send(mkTrigger("{\"action\":\"opened\"}").header("X-GitHub-Delivery", "d-1")));

    assertEquals(first.id(), replay.id());
    assertEquals(new Origin.WebhookOrigin("d-1"), first.origin());
    assertEquals(1, runRepository.findAll().size());
  }

  /* HMAC *******************************************************************/

  /// A GitHub-style `sha256=<hex>` signature passes.
  @Test
  void hmacHexWithPrefixPasses() throws Exception {
    setMode(new WebhookAuth.Hmac("X-Hub-Signature-256", Encoding.HEX, "sha256=", "gh-secret", null));
    var body = "{\"zen\":\"Keep it logically awesome.\"}";
    var signature = HexFormat.of().formatHex(mkHmac("gh-secret".getBytes(StandardCharsets.UTF_8), body));

    var run = readRun(send(mkTrigger(body).header("X-Hub-Signature-256", "sha256=%s".formatted(signature))));
    assertEquals("Keep it logically awesome.", run.input().data().get("zen"));
  }

  /// Uppercase hex and unpadded base64 carry the same bytes, so they pass too.
  @Test
  void hmacMatchesBytesNotText() throws Exception {
    var body = "{\"id\":1}";
    var digest = mkHmac("s".getBytes(StandardCharsets.UTF_8), body);
    setMode(new WebhookAuth.Hmac("X-Sig", Encoding.HEX, "", "s", null));
    send(mkTrigger(body).header("X-Sig", HexFormat.of().withUpperCase().formatHex(digest)))
        .andExpect(status().isCreated());

    setMode(new WebhookAuth.Hmac("X-Sig", Encoding.BASE64, "", "s", null));
    send(mkTrigger(body).header("X-Sig", Base64.getEncoder().withoutPadding().encodeToString(digest)))
        .andExpect(status().isCreated());
  }

  /// A Shopify-style base64 signature with no prefix passes.
  @Test
  void hmacBase64Passes() throws Exception {
    setMode(new WebhookAuth.Hmac("X-Shopify-Hmac-Sha256", Encoding.BASE64, "", "shop-secret", null));
    var body = "{\"id\":820982911946154508}";
    var signature = Base64.getEncoder().encodeToString(mkHmac("shop-secret".getBytes(StandardCharsets.UTF_8), body));

    send(mkTrigger(body).header("X-Shopify-Hmac-Sha256", signature)).andExpect(status().isCreated());
  }

  /// A signature over another body, under another secret, or missing is a 401, and no run.
  @Test
  void hmacBadSignatureIs401() throws Exception {
    setMode(new WebhookAuth.Hmac("X-Hub-Signature-256", Encoding.HEX, "sha256=", "gh-secret", null));
    var body = "{\"zen\":\"a\"}";
    var otherBody = HexFormat.of().formatHex(mkHmac("gh-secret".getBytes(StandardCharsets.UTF_8), "{\"zen\":\"b\"}"));
    var otherSecret = HexFormat.of().formatHex(mkHmac("nope".getBytes(StandardCharsets.UTF_8), body));

    send(mkTrigger(body).header("X-Hub-Signature-256", "sha256=%s".formatted(otherBody)))
        .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("unauthorized"));
    send(mkTrigger(body).header("X-Hub-Signature-256", "sha256=%s".formatted(otherSecret)))
        .andExpect(status().isUnauthorized());
    send(mkTrigger(body)).andExpect(status().isUnauthorized());
    assertTrue(runRepository.findAll().isEmpty());
  }

  /* Standard Webhooks ******************************************************/

  /// A signed delivery passes under the `webhook-*` names and Svix's `svix-*` names; a redelivery of the same id
  /// returns the run it already created.
  @Test
  void standardWebhooksPassesAndDedupesOnTheId() throws Exception {
    setMode(new WebhookAuth.StandardWebhooks(WHSEC));
    var body = "{\"type\":\"email.sent\"}";
    var now = clock.instant().getEpochSecond();
    var signature = mkStandardSignature("msg_1", now, body);

    var first = readRun(send(mkTrigger(body).header("webhook-id", "msg_1")
        .header("webhook-timestamp", String.valueOf(now)).header("webhook-signature", signature)));
    var replay = readRun(send(mkTrigger(body).header("svix-id", "msg_1")
        .header("svix-timestamp", String.valueOf(now)).header("svix-signature", signature)));

    assertEquals(first.id(), replay.id());
    assertEquals(new Origin.WebhookOrigin("msg_1"), first.origin());
  }

  /// A delivery older than 5 minutes, or signed over another body, is a 401, and no run.
  @Test
  void standardWebhooksStaleOrBadIs401() throws Exception {
    setMode(new WebhookAuth.StandardWebhooks(WHSEC));
    var body = "{\"type\":\"email.sent\"}";
    var stale = clock.instant().getEpochSecond() - 600;
    var now = clock.instant().getEpochSecond();

    send(mkTrigger(body).header("webhook-id", "msg_2").header("webhook-timestamp", String.valueOf(stale))
        .header("webhook-signature", mkStandardSignature("msg_2", stale, body)))
        .andExpect(status().isUnauthorized());
    send(mkTrigger(body).header("webhook-id", "msg_3").header("webhook-timestamp", String.valueOf(now))
        .header("webhook-signature", mkStandardSignature("msg_3", now, "{\"type\":\"other\"}")))
        .andExpect(status().isUnauthorized());
    assertTrue(runRepository.findAll().isEmpty());
  }
}
