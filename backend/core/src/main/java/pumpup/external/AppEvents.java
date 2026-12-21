package pumpup.external;

import org.bson.types.ObjectId;
import org.jspecify.annotations.Nullable;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.run.Event;
import pumpup.domain.project.Agent;
import pumpup.domain.project.Project;
import pumpup.domain.run.Run;
import pumpup.domain.integration.McpConnection;

/// App-wide Spring `ApplicationEvent` payloads used to decouple domain operations
/// from their third-party side-effects (analytics, notifications, auth, ...).
public final class AppEvents {
  private AppEvents() {
  }

  /// Fired after a new tenant is persisted during onboarding — the hook for any new-tenant setup.
  /// [AnalyticsService] group-identifies it, [NotificationService] mirrors it.
  public record TenantCreated(Tenant tenant, User user) {
  }

  /// Fired after a new user is persisted during onboarding. [AnalyticsService] identifies and tracks it,
  /// [NotificationService] notifies the org, and the auth provider syncs the user's internal id back.
  public record UserCreated(User user) {
  }

  /// Fired after a user is deleted, under the org's system principal. `ProjectService` takes them off every project.
  public record UserDeleted(User user) {
  }

  /// Fired after an agent is created in the SPA. `NudgeService` fans it out to the tenant's live tabs.
  public record AgentCreated(Agent agent) {
  }

  /// Fired exactly once per durably recorded HITL event, after the write (and any conflict retry) completes.
  /// `NoticeService` raises its [NoticeRaised], if any; `RunLoopService` wakes or spawns the run's loop.
  public record HitlEventRecorded(Event event) {
  }

  /// Fired once per recorded HITL event that notifies the project's members. [NotificationService] sends it;
  /// `NudgeService` toasts a request or exception on the open tabs.
  ///
  /// @param event the recorded event it came from
  /// @param title the text's first line, for the feed, toasts and the email subject; `body` is the full Markdown
  /// @param path the SPA deep link
  public record NoticeRaised(Kind kind, Event event, String runName, String title, String body, String path) {
    /// What the notice is about.
    public enum Kind {
      APPROVAL,
      ELICITATION,
      EXCEPTION,
      NOTE
    }
  }

  /// Fired inside the agent-delete transaction, after the agent is removed. `RunService` deletes its runs and
  /// `FormService` its forms.
  public record AgentDeleted(Agent agent) {
  }

  /// Fired after any agent write but creation — definition, files, schedule, delete.
  /// `NudgeService` fans it out to live tabs.
  public record AgentChanged(ObjectId agentId) {
  }

  /// Fired after any project write — create, edit, delete. `NudgeService` fans it out to live tabs.
  public record ProjectChanged(ObjectId projectId) {
  }

  /// Fired when a chat turn starts on a project. `NudgeService` fans it out to live tabs.
  public record AssistantChanged(ObjectId projectId) {
  }

  /// Fired inside the project-create transaction, after the insert. [NotificationService] tells the tenant's admins
  /// after commit.
  public record ProjectCreated(Project project) {
  }

  /// Fired inside the project-delete transaction, after the project is removed. `AgentService` deletes its agents,
  /// `TableService` its tables and `SessionCleanupService` its chat session;
  /// [NotificationService] tells the tenant's admins after commit.
  public record ProjectDeleted(Project project) {
  }

  /// Fired after a run and its events are hard-deleted — no event records that. `NudgeService` fans it out, and
  /// `RunJoinService` checks the wait of `parentRunId`, the run that started it (null for a first run), and cancels
  /// the runs of `join`, the deleted run's own wait. `SessionCleanupService` deletes its agent session.
  public record RunDeleted(ObjectId agentId, ObjectId runId, @Nullable ObjectId parentRunId,
      Run.@Nullable Join join) {
  }

  /// Fired after an MCP connection's status changes to `REAUTH_REQUIRED`. [NotificationService] tells the tenant's
  /// admins via `org-events`.
  public record McpConnectionReauthRequired(McpConnection connection) {
  }

  /// Fired after an MCP connection's status changes to `ACTIVE`, on a first consent or a reconnect.
  /// `McpConnectionResumeService` resumes the runs its loss stopped.
  public record McpConnectionActivated(McpConnection connection) {
  }
}
