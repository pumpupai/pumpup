package pumpup.io.rpc.hitl;

import module java.base;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;

import tools.jackson.databind.ObjectMapper;

import pumpup.BaseIntegrationTest;
import pumpup.common.auth.Role;
import pumpup.domain.auth.User;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.project.WebhookAuth;
import pumpup.io.rpc.dto.AgentDto.AgentSetWebhookAuthInput;
import pumpup.io.rpc.dto.AgentDto.AgentSetWebhookEnabledInput;
import pumpup.io.rpc.dto.AgentDto.WebhookView;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;

import static org.junit.jupiter.api.Assertions.*;

/// `agents.setWebhookAuth` and `agents.setWebhookEnabled` from the agent's Triggers card: the owner may, a member may
/// not, and the secret never comes back.
class AgentsEndpointTest extends BaseIntegrationTest {

  private static final String SECRET = "s3cret-hmac-key";

  @Autowired
  AgentsEndpoint endpoint;
  @Autowired
  ProjectService projectService;
  @Autowired
  AgentService agentService;
  @Autowired
  ObjectMapper objectMapper;

  private User owner;
  private User member;
  private Agent agent;

  /// One agent in a project made by `owner` with `member` added; its webhook starts off.
  @BeforeEach
  void setUp() {
    var tenant = mkTenant("org_test", "Test Org");
    owner = mkUser(tenant, "owner");
    member = mkUser(tenant, "member");
    setUserAuth(owner, Role.MEMBER);
    var created = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
    var project = projectService.updateMembers(created.id(), Set.of(owner.id(), member.id()));
    agent = agentService.createAgent(project.id(), "Claims", "", Steps.mkDefault(), new Document(), List.of());
  }

  /// On makes a token, a mode change keeps it, off then on replaces it.
  @Test
  void tokenFollowsOnOffNotTheMode() {
    assertNull(endpoint.get(new IdWrapper(agent.id())).webhookToken());
    var on = endpoint.setWebhookEnabled(new AgentSetWebhookEnabledInput(agent.id(), true));
    var token = on.webhookToken();
    assertNotNull(token);

    var open = endpoint.setWebhookAuth(new AgentSetWebhookAuthInput(agent.id(), new WebhookAuth.Open(null)));
    assertEquals(token, open.webhookToken());
    assertEquals(new WebhookView.OpenView(null), open.webhookAuth());

    endpoint.setWebhookEnabled(new AgentSetWebhookEnabledInput(agent.id(), false));
    var again = endpoint.setWebhookEnabled(new AgentSetWebhookEnabledInput(agent.id(), true));
    assertNotEquals(token, again.webhookToken());
    assertEquals(new WebhookView.OpenView(null), again.webhookAuth(), "the mode stays through off and on");
  }

  /// An HMAC save returns its settings without the secret.
  @Test
  void secretNeverComesBack() {
    var hmac = new WebhookAuth.Hmac("X-Signature", WebhookAuth.Encoding.HEX, "sha256=", SECRET, "X-Event-Id");
    endpoint.setWebhookAuth(new AgentSetWebhookAuthInput(agent.id(), hmac));

    var detail = endpoint.get(new IdWrapper(agent.id()));
    var view = new WebhookView.HmacView("X-Signature", WebhookAuth.Encoding.HEX, "sha256=", "X-Event-Id");
    assertEquals(view, detail.webhookAuth());
    assertFalse(objectMapper.writeValueAsString(detail).contains(SECRET));
  }

  /// A member who is not the owner is refused both calls, and the webhook stays off.
  @Test
  void memberCannotChangeTheWebhook() {
    setUserAuth(member, Role.MEMBER);
    var enable = new AgentSetWebhookEnabledInput(agent.id(), true);
    var setAuth = new AgentSetWebhookAuthInput(agent.id(), new WebhookAuth.Open(null));
    assertThrows(AccessDeniedException.class, () -> endpoint.setWebhookEnabled(enable));
    assertThrows(AccessDeniedException.class, () -> endpoint.setWebhookAuth(setAuth));
    assertNull(endpoint.get(new IdWrapper(agent.id())).webhookToken());
  }
}
