package pumpup.oss.notifications;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import pumpup.common.Utils;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.project.ProjectService;
import pumpup.external.AppEvents;
import pumpup.infra.auth.OrgDirectory;
import pumpup.infra.config.components.EnvService;
import pumpup.oss.config.OssProps;

/// Open Source outbound notification listener: dispatches HITL notices and MCP reauth alerts
/// to an optional Slack incoming webhook and optional SMTP (`spring.mail.*`).
@Slf4j
@Component
@RequiredArgsConstructor
public class OssNotificationListener {

  private static final int SLACK_SNIPPET_MAX_CHARS = 500;

  private final OssProps ossProps;
  private final ObjectProvider<JavaMailSender> mailSenderProvider;
  private final ProjectService projectService;
  private final TenantStore tenantStore;
  private final UserRepository userRepository;
  private final OrgDirectory orgDirectory;
  private final EnvService envService;
  private final RestClient.Builder restClientBuilder;

  /// Sends a HITL notice to the configured Slack webhook and emails the project's active members.
  @Async
  @EventListener
  public void onNoticeRaised(AppEvents.NoticeRaised notice) {
    var link = envService.getAppDomain() + notice.path();
    var subject = "[%s] %s".formatted(notice.runName(), notice.title());
    var snippet = Utils.truncate(notice.body(), SLACK_SNIPPET_MAX_CHARS);
    var slackText = """
        *%s*
        %s
        %s""".formatted(subject, snippet, link);
    postSlack(slackText);

    var members = projectService.findMembers(notice.event().projectId());
    var emailBody = """
        %s

        %s""".formatted(notice.body(), link);
    sendEmail(mkActiveEmails(members), subject, emailBody);
  }

  /// Alerts the configured Slack webhook and tenant admins that an MCP connection needs reconnecting.
  @Async
  @EventListener
  public void onMcpConnectionReauthRequired(AppEvents.McpConnectionReauthRequired event) {
    var connection = event.connection();
    var tenant = tenantStore.get();
    var link = envService.getAppDomain() + "/settings/mcp";
    var provider = Objects.requireNonNullElse(connection.provider(), "custom");
    var subject = "MCP connection %s needs reconnecting".formatted(connection.label());
    var body = """
        Connection %s (%s) requires re-authorization.

        %s""".formatted(connection.label(), provider, link);
    var slackText = """
        *%s*
        %s""".formatted(subject, body);
    postSlack(slackText);

    var admins = findAdmins(tenant);
    sendEmail(mkActiveEmails(admins), subject, body);
  }

  /// Active tenant users whose external id is listed as an org admin.
  private List<User> findAdmins(Tenant tenant) {
    var adminExtIds = Set.copyOf(orgDirectory.listAdminUserIds(tenant.extId()));
    var users = userRepository.findAll();
    return users.stream().filter(u -> u.isActive() && adminExtIds.contains(u.extId())).toList();
  }

  /// Non-blank emails of active users.
  private static List<String> mkActiveEmails(List<User> users) {
    return users.stream()
        .filter(User::isActive)
        .map(User::email)
        .filter(e -> !e.isBlank())
        .distinct()
        .toList();
  }

  /// Posts a plain Slack incoming-webhook payload when `app.oss.notifications.slack-webhook-url` is configured.
  private void postSlack(String text) {
    var webhookUrl = ossProps.notifications().slackWebhookUrl();
    if (webhookUrl == null || webhookUrl.isBlank())
      return;
    try {
      restClientBuilder.build()
          .post()
          .uri(webhookUrl)
          .contentType(MediaType.APPLICATION_JSON)
          .body(Map.of("text", text))
          .retrieve()
          .toBodilessEntity();
    } catch (Exception e) {
      log.warn("Failed posting OSS Slack notification: {}", e.getMessage());
    }
  }

  /// Sends an SMTP email when `JavaMailSender` (`spring.mail.host`) and `app.oss.notifications.mail-from`
  /// are configured.
  private void sendEmail(List<String> recipients, String subject, String body) {
    var mailSender = mailSenderProvider.getIfAvailable();
    var from = ossProps.notifications().mailFrom();
    if (mailSender == null || from == null || from.isBlank() || recipients.isEmpty())
      return;
    try {
      var message = new SimpleMailMessage();
      message.setFrom(from);
      message.setTo(recipients.toArray(String[]::new));
      message.setSubject(subject);
      message.setText(body);
      mailSender.send(message);
    } catch (Exception e) {
      log.warn("Failed sending OSS SMTP notification ({}): {}", subject, e.getMessage());
    }
  }
}
