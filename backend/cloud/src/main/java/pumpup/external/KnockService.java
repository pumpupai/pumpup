package pumpup.external;

import module java.base;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

import app.knock.api.client.KnockClient;
import app.knock.api.client.okhttp.KnockOkHttpClient;
import app.knock.api.core.JsonValue;
import app.knock.api.models.objects.InlineObjectRequest;
import app.knock.api.models.tenants.TenantSetParams;
import app.knock.api.models.users.IdentifyUserRequest;
import app.knock.api.models.users.InlineIdentifyUserRequest;
import app.knock.api.models.users.UserUpdateParams;
import app.knock.api.models.workflows.WorkflowTriggerParams;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.bson.types.ObjectId;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.client.RestClient;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.project.ProjectService;
import pumpup.external.AppEvents.ProjectCreated;
import pumpup.external.AppEvents.ProjectDeleted;
import pumpup.infra.auth.OrgDirectory;
import pumpup.infra.config.thirdparty.KnockProps;

import static pumpup.common.Utils.idemKey;

/// Knock notification platform: tenant mirroring, workflow triggers, and the SPA feed user token.
/// Pump Up decides *who* (explicit recipients per trigger); Knock owns *how* (channels, preferences).
// `TestConfig` mocks this bean, so no listener fires from the suite
@Slf4j
@Service
public class KnockService implements NotificationService {

  /// Workflow keys — one Knock workflow per notification category (templates live in the Knock dashboard).
  public static final String WF_WORK_REQUESTS = "work-requests";
  public static final String WF_AGENT_EXCEPTIONS = "agent-exceptions";
  public static final String WF_AGENT_NOTES = "agent-notes";
  public static final String WF_ORG_EVENTS = "org-events";

  /// Knock object collection holding each project's Slack channel data (object id = project hex).
  private static final String SLACK_COLLECTION = "apps";

  private static final Duration TOKEN_TTL = Duration.ofDays(1);
  private static final String KNOCK_OBJECTS_URL = "https://api.knock.app/v1/objects/%s/%s";
  // a grant maps each permission to a list of limits; one empty limit means none
  private static final List<Map<String, Object>> NO_LIMITS = List.of(Map.of());
  private static final Map<String, Object> TENANT_SLACK_GRANT = Map.of("slack/channels_read", NO_LIMITS);
  private static final Map<String, Object> APP_SLACK_GRANT = Map.of("channel_data/read", NO_LIMITS,
      "channel_data/write", NO_LIMITS);

  private final Clock clock;
  private final UserRepository userRepository;
  private final TenantStore tenantStore;
  private final ProjectService projectService;
  private final OrgDirectory orgDirectory;
  private final KnockProps config;

  /// Builds the API client from the configured secret key.
  private final KnockClient knock;
  private final JWSSigner signer;
  // endpoints knock-java 1.0.0 lacks (preference center link)
  private final RestClient api;

  /// Wires the collaborators and builds the API client + JWT signer eagerly, so a bad key fails at boot.
  public KnockService(Clock clock, UserRepository userRepository, TenantStore tenantStore,
      ProjectService projectService, OrgDirectory orgDirectory, KnockProps config, RestClient.Builder restClient) {
    this.clock = clock;
    this.userRepository = userRepository;
    this.tenantStore = tenantStore;
    this.projectService = projectService;
    this.orgDirectory = orgDirectory;
    this.config = config;

    // setup
    knock = KnockOkHttpClient.builder().apiKey(config.secretKey()).build();
    signer = mkSigner();
    api = restClient.baseUrl("https://api.knock.app")
        .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(config.secretKey()))
        .build();
    log.info("Starting knock");
  }

  /// Mints the SPA feed token (enhanced security mode): RS256 over the dashboard signing key,
  /// `sub` = user hex, 1-day expiry.
  public String issueUserToken(ObjectId userId) {
    var claims = mkClaims(userId).build();
    return signToken(claims);
  }

  /// Mints the org Slack settings token: the feed claims plus a read grant on the org's Slack connection.
  public String issueSlackToken(ObjectId userId, ObjectId tenantId) {
    var tenantUrl = KNOCK_OBJECTS_URL.formatted("$tenants", tenantId);
    var grants = Map.of(tenantUrl, TENANT_SLACK_GRANT);
    var claims = mkClaims(userId).claim("grants", grants).build();
    return signToken(claims);
  }

  /// Mints a project's Slack channels token: the org Slack grant plus read and write on the project's channel picks.
  public String issueProjectSlackToken(ObjectId userId, ObjectId tenantId, ObjectId projectId) {
    var tenantUrl = KNOCK_OBJECTS_URL.formatted("$tenants", tenantId);
    var appUrl = KNOCK_OBJECTS_URL.formatted(SLACK_COLLECTION, projectId);
    var grants = Map.of(tenantUrl, TENANT_SLACK_GRANT, appUrl, APP_SLACK_GRANT);
    var claims = mkClaims(userId).claim("grants", grants).build();
    return signToken(claims);
  }

  /// The user-token claims every Knock token carries: `sub` = user hex, `iat`, 1-day `exp`.
  private JWTClaimsSet.Builder mkClaims(ObjectId userId) {
    var now = clock.instant();
    var exp = now.plus(TOKEN_TTL);
    return new JWTClaimsSet.Builder()
        .subject(userId.toHexString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(exp));
  }

  /// RS256-signs the claims with the dashboard signing key.
  @SneakyThrows
  private String signToken(JWTClaimsSet claims) {
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
    jwt.sign(signer);
    return jwt.serialize();
  }

  /// The user's hosted preference center link — Knock-signed, never expires.
  public String mkPreferencesUrl(ObjectId userId) {
    var resp = api.post()
        .uri("/v1/users/{id}/preference_center/signed_url", userId.toHexString())
        .retrieve()
        .requiredBody(SignedUrlResp.class);
    return resp.url();
  }

  private record SignedUrlResp(String url) {
  }

  /// Parses the dashboard signing key (raw or base64-wrapped PKCS8 PEM) into the RS256 signer.
  private JWSSigner mkSigner() {
    var raw = config.signingKey();
    var pem = raw.startsWith("-----BEGIN") ? raw : new String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8);
    var key = PEMDecoder.of().decode(pem, PrivateKey.class);
    return new RSASSASigner(key);
  }

  /// Mirrors a new org as a Knock tenant (id = org hex) — scopes branding / preference defaults /
  /// the future Slack connection. Knock tenants hold no user membership; recipients stay explicit.
  @Async
  @EventListener
  public void onTenantCreated(AppEvents.TenantCreated e) {
    var tenant = e.tenant();
    var name = JsonValue.from(tenant.name());
    var params = TenantSetParams.builder()
        .id(tenant.id().toHexString())
        .putAdditionalBodyProperty("name", name)
        .build();
    knock.tenants().set(params);
    log.info("Upserted knock tenant {}", tenant.id());
  }

  /// Registers a new member with Knock and tells the org's admins — `org-events`, the new user excluded.
  @Async
  @EventListener
  public void onUserCreated(AppEvents.UserCreated e) {
    var user = e.user();
    var tenant = tenantStore.get();
    identifyUser(user);
    // the first user of a new org is its admin, with no one to tell
    var recipients = findAdmins(tenant).stream().filter(u -> !u.id().equals(user.id())).toList();
    var data = Map.<String, Object> of("kind", "user_joined", "name", user.fullName(), "org", tenant.name());
    runTrigger(new NotificationTrigger(WF_ORG_EVENTS, data), recipients, tenant.id(),
        idemKey("user_joined", user.id()));
  }

  /// Registers the user with Knock (id, email, name), so their preference center link resolves.
  public void identifyUser(User u) {
    var identity = IdentifyUserRequest.builder().email(u.email()).name(u.fullName()).build();
    var params = UserUpdateParams.builder().userId(u.id().toHexString()).identifyUserRequest(identity).build();
    knock.users().update(params);
  }

  /// Tells the org's admins of a new project — `org-events`.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onProjectCreated(ProjectCreated e) {
    // after commit, so a rolled-back create tells nobody
    var project = e.project();
    var tenant = tenantStore.get();
    var recipients = findAdmins(tenant);
    var data = Map.<String, Object> of("kind", "project_created", "name", project.name(), "path",
        "/projects/%s".formatted(project.id()));
    runTrigger(new NotificationTrigger(WF_ORG_EVENTS, data), recipients, tenant.id(),
        idemKey("project_created", project.id()));
  }

  /// Tells the org's admins of a deleted project — `org-events`, with no link.
  @Async
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void onProjectDeleted(ProjectDeleted e) {
    // after commit, so a rolled-back delete tells nobody
    var project = e.project();
    var tenant = tenantStore.get();
    var recipients = findAdmins(tenant);
    var data = Map.<String, Object> of("kind", "project_deleted", "name", project.name());
    runTrigger(new NotificationTrigger(WF_ORG_EVENTS, data), recipients, tenant.id(),
        idemKey("project_deleted", project.id()));
  }

  /// Tells the org's admins that an MCP connection needs reconnecting — `org-events`.
  @Async
  @EventListener
  public void onMcpConnectionReauthRequired(AppEvents.McpConnectionReauthRequired e) {
    var connection = e.connection();
    var tenant = tenantStore.get();
    // admins alone can reconnect
    var recipients = findAdmins(tenant);
    var data = Map.<String, Object> of("kind", "mcp_reauth", "label", connection.label(),
        "provider", Objects.requireNonNullElse(connection.provider(), "custom"), "path", "/settings/mcp");
    // the switch time keeps a later break of the same connection from deduping into this one
    var key = "%s:%s".formatted(idemKey("mcp_reauth", connection.id()), connection.audit().lastModifiedAt());
    runTrigger(new NotificationTrigger(WF_ORG_EVENTS, data), recipients, tenant.id(), key);
  }

  /// The tenant's active users who are org admins.
  private List<User> findAdmins(Tenant tenant) {
    var adminExtIds = Set.copyOf(orgDirectory.listAdminUserIds(tenant.extId()));
    var users = userRepository.findAll();
    return mkRecipients(users).stream().filter(u -> adminExtIds.contains(u.extId())).toList();
  }

  /// Sends a notice to the project's active members, and to its Slack channels for a request or a sent note.
  @Async
  @EventListener
  public void onNoticeRaised(AppEvents.NoticeRaised n) {
    var event = n.event();
    var members = projectService.findMembers(event.projectId());
    var recipients = mkRecipients(members);
    var trigger = mkTrigger(n);
    // notify:<event id> as the Idempotency-Key — belt-and-braces over the once-per-record publish
    runTrigger(trigger, recipients, tenantStore.get().id(), idemKey("notify", event.id()));
  }

  /// A workflow run to request: the workflow key + the structured `data` its templates render.
  ///
  /// @param slackProjectId the project whose Slack channels also get this notification; null for none
  public record NotificationTrigger(String workflowKey, Map<String, Object> data, @Nullable ObjectId slackProjectId) {
    /// A trigger for users only, with no Slack channels.
    public NotificationTrigger(String workflowKey, Map<String, Object> data) {
      this(workflowKey, data, null);
    }
  }

  /// Maps a notice to its workflow trigger. `projectId`/`agentId`/`runId` ride along unrendered.
  static NotificationTrigger mkTrigger(AppEvents.NoticeRaised n) {
    var event = n.event();
    // projectId is what a project-scoped in-app feed filters on (Knock trigger-data filtering)
    var data = Map.<String, Object> of("kind", n.kind().name().toLowerCase(Locale.ROOT), "run", n.runName(),
        "title", n.title(), "body", n.body(), "path", n.path(), "projectId", event.projectId().toHexString(),
        "agentId", event.agentId().toHexString(), "runId", event.runId().toHexString());
    return switch (n.kind()) {
      // a request or a sent note also posts to the project's Slack channels
      case APPROVAL, ELICITATION -> new NotificationTrigger(WF_WORK_REQUESTS, data, event.projectId());
      case EXCEPTION -> new NotificationTrigger(WF_AGENT_EXCEPTIONS, data);
      case NOTE -> new NotificationTrigger(WF_AGENT_NOTES, data, event.projectId());
    };
  }

  /// The active users — the recipient-resolution core.
  static List<User> mkRecipients(List<User> users) {
    return users.stream().filter(User::isActive).toList();
  }

  /// One workflow trigger: inline-identified recipients (Knock upserts on the fly) plus the trigger's Slack app
  /// object, tenant-scoped, deduped by the Idempotency-Key (24h window).
  private void runTrigger(NotificationTrigger t, List<User> recipients, ObjectId tenantId, String idempotencyKey) {
    if (recipients.isEmpty() && t.slackProjectId() == null) {
      log.debug("Skipping knock trigger {} — no recipients", t.workflowKey());
      return;
    }
    var data = WorkflowTriggerParams.Data.builder();
    t.data().forEach((k, v) -> data.putAdditionalProperty(k, JsonValue.from(v)));
    var params = WorkflowTriggerParams.builder()
        .key(t.workflowKey())
        .tenant(tenantId.toHexString())
        .data(data.build())
        .putAdditionalHeader("Idempotency-Key", idempotencyKey);
    recipients.forEach(u -> params.addRecipient(mkInlineUser(u)));
    // the project's object holds its Slack channel(s), the tenant the workspace token; Knock skips the Slack step
    // for users, who have no Slack channel data
    if (t.slackProjectId() instanceof ObjectId projectId) {
      var project = InlineObjectRequest.builder().collection(SLACK_COLLECTION).id(projectId.toHexString()).build();
      params.addRecipient(project);
    }
    knock.workflows().trigger(params.build());
    log.info("Triggered knock workflow {} for {} recipients", t.workflowKey(), recipients.size());
  }

  /// Full inline identification — id (our hex), email, name — so users just work with no sync/backfill.
  private static InlineIdentifyUserRequest mkInlineUser(User u) {
    return InlineIdentifyUserRequest.builder()
        .id(u.id().toHexString())
        .email(u.email())
        .name(u.fullName())
        .build();
  }
}
