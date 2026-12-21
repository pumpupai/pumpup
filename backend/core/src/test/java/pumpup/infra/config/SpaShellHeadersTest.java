package pumpup.infra.config;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import pumpup.BaseIntegrationTest;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

/// SPA routes match no API chain, so the catch-all `spaShellFilterChain` must still send the security headers
/// (CASA DAST).
@AutoConfigureMockMvc
class SpaShellHeadersTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;

  /// A history-router path gets HSTS, nosniff, frame deny and the CSP.
  @Test
  void spaRouteCarriesSecurityHeaders() throws Exception {
    mvc.perform(get("/onboarding").secure(true))
        .andExpect(header().exists("Strict-Transport-Security"))
        .andExpect(header().string("X-Content-Type-Options", "nosniff"))
        .andExpect(header().string("X-Frame-Options", "DENY"))
        .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")));
  }
}
