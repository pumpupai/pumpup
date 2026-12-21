package pumpup.oss.notifications;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.common.Types;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.project.ProjectService;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload;
import pumpup.external.AppEvents.McpConnectionReauthRequired;
import pumpup.external.AppEvents.NoticeRaised;
import pumpup.external.AppEvents.NoticeRaised.Kind;
import pumpup.infra.auth.OrgDirectory;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.oss.config.OssProps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/// Unit tests for [OssNotificationListener] Slack webhook and SMTP dispatch.
class OssNotificationListenerTest {

  private static final String SLACK_URL = "https://hooks.slack.test/services/T00/B00/XXX";

  private static EnvService mkEnvService() {
    var props = new PUConfigProps(List.of("https://ce.pumpup.test"), "https://ce.pumpup.test", "", "", false, 0, 0,
        List.of());
    return new EnvService(new MockEnvironment(), props);
  }

  private static OssProps mkProps(String mailFrom, String slackWebhookUrl) {
    return new OssProps(
        new OssProps.Storage("/tmp"),
        new OssProps.Auth("Acme", Duration.ofDays(7)),
        new OssProps.Notifications(mailFrom, slackWebhookUrl),
        new OssProps.Telemetry(false));
  }

  @Test
  void onNoticeRaisedPostsSlackAndEmailsActiveMembers() {
    var projectId = new ObjectId();
    var tenant = Tenant.create("default", "Acme").withId(new ObjectId());
    var active = User.create("sub-1", "alice@acme.test", "Alice");
    var inactive = User.create("sub-2", "bob@acme.test", "Bob").withIsActive(false);

    var projectService = mock(ProjectService.class);
    when(projectService.findMembers(projectId)).thenReturn(List.of(active, inactive));

    var mailSender = mock(JavaMailSender.class);
    var beanFactory = new StaticListableBeanFactory(Map.of("mailSender", mailSender));

    var restBuilder = RestClient.builder();
    var server = MockRestServiceServer.bindTo(restBuilder).build();
    server.expect(requestTo(SLACK_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(content().string(containsString("Approve refund")))
        .andExpect(content().string(containsString("https://ce.pumpup.test/projects/p1/runs/r1")))
        .andRespond(withSuccess());

    var listener = new OssNotificationListener(
        mkProps("noreply@acme.test", SLACK_URL),
        beanFactory.getBeanProvider(JavaMailSender.class),
        projectService,
        mock(TenantStore.class),
        mock(UserRepository.class),
        mock(OrgDirectory.class),
        mkEnvService(),
        restBuilder);

    var event = Event.of(projectId, new ObjectId(), new ObjectId(), Types.Actor.AGENT, Types.Actor.AGENT,
        new Payload.Note("Approve refund", true)).withId(new ObjectId());
    listener.onNoticeRaised(
        new NoticeRaised(Kind.APPROVAL, event, "Billing Run", "Approve refund", "Refund $42?", "/projects/p1/runs/r1"));

    server.verify();
    var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(captor.capture());
    var msg = captor.getValue();
    assertThat(msg.getFrom()).isEqualTo("noreply@acme.test");
    assertThat(msg.getTo()).containsExactly("alice@acme.test");
    assertThat(msg.getSubject()).isEqualTo("[Billing Run] Approve refund");
    assertThat(msg.getText()).contains("Refund $42?").contains("https://ce.pumpup.test/projects/p1/runs/r1");
  }

  @Test
  void onMcpConnectionReauthRequiredNotifiesAdminsOnly() {
    var tenantId = new ObjectId();
    var tenant = Tenant.create("default", "Acme").withId(tenantId);
    var admin = User.create("sub-admin", "admin@acme.test", "Admin");
    var member = User.create("sub-member", "member@acme.test", "Member");

    var tenantStore = mock(TenantStore.class);
    when(tenantStore.get()).thenReturn(tenant);
    var userRepo = mock(UserRepository.class);
    when(userRepo.findAll()).thenReturn(List.of(admin, member));
    var orgDirectory = mock(OrgDirectory.class);
    when(orgDirectory.listAdminUserIds("default")).thenReturn(List.of("sub-admin"));

    var mailSender = mock(JavaMailSender.class);
    var beanFactory = new StaticListableBeanFactory(Map.of("mailSender", mailSender));

    var restBuilder = RestClient.builder();
    var server = MockRestServiceServer.bindTo(restBuilder).build();
    server.expect(requestTo(SLACK_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().string(containsString("github")))
        .andExpect(content().string(containsString("https://ce.pumpup.test/settings/mcp")))
        .andRespond(withSuccess());

    var listener = new OssNotificationListener(
        mkProps("noreply@acme.test", SLACK_URL),
        beanFactory.getBeanProvider(JavaMailSender.class),
        mock(ProjectService.class),
        tenantStore,
        userRepo,
        orgDirectory,
        mkEnvService(),
        restBuilder);

    var conn = mock(McpConnection.class);
    when(conn.label()).thenReturn("github");
    when(conn.provider()).thenReturn("github");

    listener.onMcpConnectionReauthRequired(new McpConnectionReauthRequired(conn));

    server.verify();
    var captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(captor.capture());
    assertThat(captor.getValue().getTo()).containsExactly("admin@acme.test");
    assertThat(captor.getValue().getSubject()).contains("github");
  }

  @Test
  void noOpsWhenSlackAndMailAreUnconfigured() {
    var projectId = new ObjectId();
    var projectService = mock(ProjectService.class);
    when(projectService.findMembers(projectId)).thenReturn(List.of());
    var restBuilder = mock(RestClient.Builder.class);
    var emptyBeans = new StaticListableBeanFactory();

    var listener = new OssNotificationListener(
        mkProps("", ""),
        emptyBeans.getBeanProvider(JavaMailSender.class),
        projectService,
        mock(TenantStore.class),
        mock(UserRepository.class),
        mock(OrgDirectory.class),
        mkEnvService(),
        restBuilder);

    var event = Event.of(projectId, new ObjectId(), new ObjectId(), Types.Actor.AGENT,
        Types.Actor.AGENT, new Payload.Note("hi", true)).withId(new ObjectId());
    listener.onNoticeRaised(new NoticeRaised(Kind.NOTE, event, "Run", "Hi", "Body", "/projects/p1"));

    verifyNoInteractions(restBuilder);
  }
}
