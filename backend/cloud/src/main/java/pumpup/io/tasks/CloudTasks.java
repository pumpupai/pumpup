package pumpup.io.tasks;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;

import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.domain.auth.AuthService;
import pumpup.infra.config.components.EnvService;

/// Scheduled jobs of the cloud pod.
@Slf4j
@RequiredArgsConstructor
@Component
public class CloudTasks {

  private final ControlPlaneApi controlPlaneApi;
  private final AuthService authService;
  private final EnvService envService;

  /// Hourly (with random startup jitter), deletes the users who have left the pod's Clerk org. Off under test.
  @Scheduled(fixedDelay = 60, initialDelayString = "#{T(java.util.concurrent.ThreadLocalRandom).current().nextInt(1, 15)}", timeUnit = TimeUnit.MINUTES)
  public void syncOrgMembers() {
    if (!envService.inTestMode())
      deleteFormerMembers();
  }

  /// Deletes the pod's users missing from the Control Plane's current member list.
  private void deleteFormerMembers() {
    // deleteUser sets the tenant's system principal; clear it so the next job starts without one
    SecurityContextHolder.clearContext();
    List<String> memberIds;
    try {
      memberIds = controlPlaneApi.listMembers();
    } catch (ResourceAccessException e) {
      log.warn("Org member sync failed, will retry next tick: {}", e.getMessage());
      return;
    }
    var memberExtIds = Set.copyOf(memberIds);
    authService.deleteFormerMembers(memberExtIds);
    SecurityContextHolder.clearContext();
  }
}
