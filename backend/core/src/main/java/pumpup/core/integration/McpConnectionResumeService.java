package pumpup.core.integration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import pumpup.core.hitl.EventIngestService;
import pumpup.domain.auth.TenantStore;
import pumpup.domain.common.Types;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.external.AppEvents.McpConnectionActivated;
import pumpup.infra.auth.AuthUtils;

/// Resumes the runs an unauthorized MCP connection stopped once their project's connections are all `ACTIVE` again.
/// Apart
/// from [McpConnectionService], which `EventIngestService` depends on.
@Slf4j
@Service
@RequiredArgsConstructor
public class McpConnectionResumeService {

  private final TenantStore tenantStore;
  private final ProjectRepository projectRepository;
  private final RunRepository runRepository;
  private final McpConnectionService mcpConnectionService;
  private final EventIngestService eventIngestService;

  /// Resume the `autoResume` runs of each project that binds the connection and has no other unauthorized one.
  @Async
  @EventListener
  public void onMcpConnectionActivated(McpConnectionActivated e) {
    var connection = e.connection();
    var tenant = tenantStore.get();
    // the consent callback has no principal, so run under the org system token
    AuthUtils.setCurrentAuthExplicitly(AuthUtils.getOrgSystemToken(tenant));
    try {
      var reason = "%s reconnected".formatted(connection.label());
      var runs = projectRepository.findByMcpConnections(connection.id()).stream()
          .filter(project -> mcpConnectionService.findUnauthorizedConnections(project).isEmpty())
          .flatMap(project -> runRepository.findByProjectIdAndAutoResumeTrue(project.id()).stream())
          .toList();
      runs.forEach(run -> doResume(run, reason));
      log.info("mcp connection {} active: {} runs resumed", connection.id(), runs.size());
    } finally {
      SecurityContextHolder.clearContext();
    }
  }

  /// Resume one run; a failure is logged so the rest still resume.
  private void doResume(Run run, String reason) {
    try {
      eventIngestService.resumeRun(run.id(), reason, Types.Actor.PLATFORM);
    } catch (RuntimeException e) {
      // a second reconnect's listener can reach the same run first
      log.warn("mcp auto-resume of run {} failed: {}", run.id(), e.getMessage());
    }
  }
}
