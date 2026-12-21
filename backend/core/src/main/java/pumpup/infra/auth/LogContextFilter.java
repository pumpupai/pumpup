package pumpup.infra.auth;

import module java.base;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/// Stamps the authenticated tenant/user (internal ids only, no PII) into the MDC so every log
/// line on the request thread is tenant-attributable (surfaces as labels in Cloud Logging).
@Component
public class LogContextFilter extends OncePerRequestFilter implements Ordered {

  public static final String MDC_TENANT_ID = "tenantId";
  public static final String MDC_USER_ID = "userId";
  /// Set by the run loop on its own thread, not by this filter.
  public static final String MDC_RUN_ID = "runId";

  /// After Spring Security's chain (DEFAULT_FILTER_ORDER = -100) so the principal is resolved.
  private static final int ORDER = -90;

  /// Stamp tenant/user MDC for the request thread, then clear it once the chain completes.
  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var principal = CurrentUserService.getPrincipalFromAuthentication(AuthUtils.getAuth());
    if (principal != null) {
      MDC.put(MDC_TENANT_ID, principal.tenantId().toHexString());
      MDC.put(MDC_USER_ID, principal.userId().toHexString());
    }
    try {
      chain.doFilter(request, response);
    } finally {
      MDC.remove(MDC_TENANT_ID);
      MDC.remove(MDC_USER_ID);
    }
  }

  @Override
  public int getOrder() {
    return ORDER;
  }
}
