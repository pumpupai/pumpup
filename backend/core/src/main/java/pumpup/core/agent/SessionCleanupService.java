package pumpup.core.agent;

import lombok.RequiredArgsConstructor;

import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import pumpup.external.AppEvents;
import pumpup.external.AppEvents.ProjectDeleted;

/// Deletes the agent session of a deleted run or project, in the delete's transaction.
@Service
@RequiredArgsConstructor
public class SessionCleanupService {

  @Qualifier("agentSessionService")
  private final SessionService sessionService;

  /// Delete the run's agent session; its id is the run id.
  @EventListener
  public void onRunDeleted(AppEvents.RunDeleted e) {
    sessionService.delete(e.runId().toString());
  }

  /// Delete the assistant's session; its id is the project id.
  @EventListener
  public void onProjectDeleted(ProjectDeleted e) {
    sessionService.delete(e.project().id().toString());
  }
}
