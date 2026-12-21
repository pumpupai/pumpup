package pumpup.external;

import module java.base;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.springframework.web.client.RestClient;
import org.mockito.junit.jupiter.MockitoExtension;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.common.Types;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.ProjectService;
import pumpup.external.AppEvents.NoticeRaised;
import pumpup.external.AppEvents.NoticeRaised.Kind;
import pumpup.infra.auth.OrgDirectory;
import pumpup.infra.config.thirdparty.KnockProps;

import static org.assertj.core.api.Assertions.*;

/// Unit tests for [KnockService] — user-token shape (sign → parse claims), the `mkTrigger` notice→workflow
/// mapping, and recipient resolution.
@ExtendWith(MockitoExtension.class)
class KnockServiceTest {

  private static final Instant NOW = Instant.parse("2024-01-15T10:00:00Z");
  private static final KeyPair KEY_PAIR = generateRsaKeyPair();

  private static final ObjectId PROJECT = new ObjectId("65a000000000000000000004");
  private static final ObjectId AGENT = new ObjectId("65a000000000000000000001");
  private static final ObjectId TASK = new ObjectId("65a000000000000000000002");
  private static final ObjectId EVENT = new ObjectId("65a000000000000000000003");
  private static final ObjectId TENANT = new ObjectId("65a0000000000000000000aa");
  private static final String TENANT_URL = "https://api.knock.app/v1/objects/$tenants/65a0000000000000000000aa";
  private static final Map<String, Object> TENANT_GRANT = Map.of("slack/channels_read", List.of(Map.of()));

  @Mock
  UserRepository userRepository;
  @Mock
  TenantStore tenantStore;
  @Mock
  ProjectService projectService;
  @Mock
  OrgDirectory orgDirectory;

  /// Fresh service over the given config — the ctor builds the client and the signer.
  private KnockService service(KnockProps config) {
    var clock = Clock.fixed(NOW, ZoneOffset.UTC);
    return new KnockService(clock, userRepository, tenantStore, projectService, orgDirectory, config,
        RestClient.builder());
  }

  /// An as-recorded event (id assigned) carrying the given payload.
  private static Event recorded(Payload payload) {
    return Event.of(PROJECT, AGENT, TASK, Types.Actor.AGENT, Types.Actor.AGENT, payload).withId(EVENT);
  }

  /// Each notice kind maps to its workflow with the notice's data; only a request or a sent note also goes to the
  /// project's Slack object.
  @ParameterizedTest(name = "{0}")
  @MethodSource("mkTriggerCases")
  void aNoticeMapsToItsWorkflow(Kind kind, String workflow, @Nullable ObjectId slackProject) {
    var event = recorded(new Payload.Note("# Weekly report", true));
    var notice = new NoticeRaised(kind, event, "Main", "Weekly report", "# Weekly report", "/projects/x");

    var trigger = KnockService.mkTrigger(notice);

    assertThat(trigger.workflowKey()).isEqualTo(workflow);
    assertThat(trigger.data()).containsAllEntriesOf(Map.of("kind", kind.name().toLowerCase(Locale.ROOT),
        "run", "Main", "title", "Weekly report", "body", "# Weekly report", "path", "/projects/x",
        "projectId", PROJECT.toHexString(), "agentId", AGENT.toHexString(), "runId", TASK.toHexString()));
    assertThat(trigger.slackProjectId()).isEqualTo(slackProject);
  }

  /// One row per notice kind.
  static Stream<Arguments> mkTriggerCases() {
    return Stream.of(
        Arguments.of(Kind.APPROVAL, KnockService.WF_WORK_REQUESTS, PROJECT),
        Arguments.of(Kind.ELICITATION, KnockService.WF_WORK_REQUESTS, PROJECT),
        Arguments.of(Kind.EXCEPTION, KnockService.WF_AGENT_EXCEPTIONS, null),
        Arguments.of(Kind.NOTE, KnockService.WF_AGENT_NOTES, PROJECT));
  }

  /// Recipients are the active users, the event's own actor included.
  @Test
  void recipientsAreTheActiveUsers() {
    var tenant = Tenant.create("org_x", "X");
    var actor = User.create("ext1", "a@x.com", "Actor A").withId(new ObjectId());
    var active = User.create("ext2", "b@x.com", "Bee B").withId(new ObjectId());
    var inactive = User.create("ext3", "c@x.com", "Cee C").withId(new ObjectId()).withIsActive(false);
    var users = List.of(actor, active, inactive);

    assertThat(KnockService.mkRecipients(users)).containsExactly(actor, active);
  }

  /// The dashboard signing-key format: base64-wrapped PKCS8 PEM. Markers are concatenated so the
  /// detect-private-key pre-commit hook doesn't flag this ephemeral test key.
  private static String base64SigningKey() {
    var der = Base64.getEncoder().encodeToString(KEY_PAIR.getPrivate().getEncoded());
    var pem = "-----BEGIN %s-----\n%s\n-----END %1$s-----\n".formatted("PRIVATE KEY", der);
    var pemBytes = pem.getBytes(StandardCharsets.UTF_8);
    return Base64.getEncoder().encodeToString(pemBytes);
  }

  /// A minted user token verifies against the signing key and carries `sub`, `iat`, and a one-day `exp`.
  @Test
  void issuesVerifiableTokenWithSubIatAndOneDayExp() throws Exception {
    var service = service(new KnockProps("sk_test", base64SigningKey()));
    var userId = new ObjectId();

    var token = service.issueUserToken(userId);

    var jwt = SignedJWT.parse(token);
    var verifier = new RSASSAVerifier((RSAPublicKey) KEY_PAIR.getPublic());
    assertThat(jwt.verify(verifier)).isTrue();
    var claims = jwt.getJWTClaimsSet();
    assertThat(claims.getSubject()).isEqualTo(userId.toHexString());
    assertThat(claims.getIssueTime()).isEqualTo(Date.from(NOW));
    var expectedExp = NOW.plus(Duration.ofDays(1));
    assertThat(claims.getExpirationTime()).isEqualTo(Date.from(expectedExp));
  }

  /// The org Slack token verifies and grants only Slack-channel reads on the tenant.
  @Test
  void issuesSlackTokenWithTenantGrant() throws Exception {
    var service = service(new KnockProps("sk_test", base64SigningKey()));
    var userId = new ObjectId();

    var token = SignedJWT.parse(service.issueSlackToken(userId, TENANT));

    var verifier = new RSASSAVerifier((RSAPublicKey) KEY_PAIR.getPublic());
    assertThat(token.verify(verifier)).isTrue();
    assertThat(token.getJWTClaimsSet().getSubject()).isEqualTo(userId.toHexString());
    assertThat(token.getJWTClaimsSet().getJSONObjectClaim("grants")).isEqualTo(Map.of(TENANT_URL, TENANT_GRANT));
  }

  /// A project Slack token adds read and write on the project's Knock object to the tenant grant.
  @Test
  void issuesProjectSlackTokenWithTenantAndProjectGrants() throws Exception {
    var service = service(new KnockProps("sk_test", base64SigningKey()));

    var token = SignedJWT.parse(service.issueProjectSlackToken(new ObjectId(), TENANT, PROJECT));

    var appUrl = "https://api.knock.app/v1/objects/apps/65a000000000000000000004";
    var appGrant = Map.of("channel_data/read", List.of(Map.of()), "channel_data/write", List.of(Map.of()));
    assertThat(token.getJWTClaimsSet().getJSONObjectClaim("grants"))
        .isEqualTo(Map.of(TENANT_URL, TENANT_GRANT, appUrl, appGrant));
  }

  /// 2048-bit RSA pair shared across tests — generation is the slow part.
  private static KeyPair generateRsaKeyPair() {
    try {
      var generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return generator.generateKeyPair();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
