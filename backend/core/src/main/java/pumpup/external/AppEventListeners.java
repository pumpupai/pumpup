package pumpup.external;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;

/// Auth-event reactions to third-party side effects — dormant: the external auth provider owns login/logout,
/// so the listeners below are commented out rather than deleted.
@Slf4j
@Component
@RequiredArgsConstructor
public class AppEventListeners {

  private final AnalyticsService analytics;

  //  Unused with external auth service
  //  @EventListener
  //  public void onSuccess(AuthenticationSuccessEvent success) {
  //    analytics.capture("user:user_login", Map.of(), success.getAuthentication());
  //  }
  //
  //  @EventListener
  //  public void onFailure(AbstractAuthenticationFailureEvent failures) {
  //    log.info("Login failed: {}", failures.getAuthentication().getPrincipal());
  //    // analytics.capture("user:user_login_failed");
  //  }

}
