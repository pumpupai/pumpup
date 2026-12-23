package pumpup.infra.auth;

import module java.base;

import jakarta.servlet.FilterChain;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;

import pumpup.common.auth.Plan;

import static org.assertj.core.api.Assertions.*;

/// Unit test: [LogContextFilter] stamps MDC tenant/user for the request thread and clears them once the chain
/// completes, and no-ops when there's no authenticated principal.
class LogContextFilterTest {

  private final LogContextFilter filter = new LogContextFilter();

  /// Clears the security context and MDC after each test — both are thread-locals the next test's thread
  /// would otherwise inherit.
  @AfterEach
  void cleanup() {
    SecurityContextHolder.clearContext();
    MDC.clear();
  }

  /// An authenticated request has tenant/user MDC set for the length of the filter chain, then cleared once
  /// it returns.
  @Test
  void stampsTenantAndUserDuringRequestThenClears() throws Exception {
    var tenantId = new ObjectId();
    var principal = new SystemPrincipal(tenantId, "ext-tenant", Plan.CLOUD);
    SecurityContextHolder.getContext().setAuthentication(
        new PreAuthenticatedAuthenticationToken(principal, null, principal.getAuthorities()));

    var seen = new HashMap<String, String>();
    FilterChain chain = (req, res) -> {
      seen.put(LogContextFilter.MDC_TENANT_ID, MDC.get(LogContextFilter.MDC_TENANT_ID));
      seen.put(LogContextFilter.MDC_USER_ID, MDC.get(LogContextFilter.MDC_USER_ID));
    };

    filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);

    assertThat(seen).containsEntry(LogContextFilter.MDC_TENANT_ID, tenantId.toHexString());
    assertThat(seen).containsEntry(LogContextFilter.MDC_USER_ID, SystemPrincipal.SYSTEM_USER_ID.toHexString());
    assertThat(MDC.get(LogContextFilter.MDC_TENANT_ID)).isNull();
    assertThat(MDC.get(LogContextFilter.MDC_USER_ID)).isNull();
  }

  /// No authenticated principal means no MDC tenant/user stamp at all.
  @Test
  void noContextWhenUnauthenticated() throws Exception {
    var seen = new HashMap<String, String>();
    FilterChain chain = (req, res) -> seen.put(LogContextFilter.MDC_TENANT_ID, MDC.get(LogContextFilter.MDC_TENANT_ID));

    filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);

    assertThat(seen.get(LogContextFilter.MDC_TENANT_ID)).isNull();
  }
}
