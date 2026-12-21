package pumpup.io.api.common;

import module java.base;

import org.apache.catalina.connector.ClientAbortException;
import org.apache.coyote.CloseNowException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.converter.HttpMessageNotWritableException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import jakarta.servlet.ServletException;

import pumpup.external.AnalyticsService;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/// Which failures the advice treats as ours: a client hanging up mid-response is expected teardown,
/// everything else is a reportable fault.
@ExtendWith(MockitoExtension.class)
class GlobalExceptionHandlerTest {

  @Mock
  AnalyticsService analytics;

  private MockMvc mvc;

  /// Standalone MVC — the advice under test plus a controller that fails in each shape.
  @BeforeEach
  void setUp() {
    mvc = MockMvcBuilders.standaloneSetup(new FailingController())
        .setControllerAdvice(new GlobalExceptionHandler(analytics))
        .build();
  }

  /// The two ways Tomcat reports a departed client, and a genuine server fault for contrast.
  @RestController
  static class FailingController {

    /// HTTP/2 stream reset mid-write — the trace filed as pumpupai/monorepo#109, thrown while streaming a static
    /// asset.
    @GetMapping("/fail/rst")
    String rst() throws IOException {
      throw new CloseNowException(
          "Connection [2e86b8], Stream [1], This stream is in state [CLOSED_RST_RX] and is not writable");
    }

    /// The HTTP/1.1 twin — socket gone, Tomcat wraps the write failure.
    @GetMapping("/fail/abort")
    String abort() throws IOException {
      throw new ClientAbortException(new IOException("Broken pipe"));
    }

    /// The RPC twin filed as pumpupai/monorepo#145 — the write died inside the message converter, so the Tomcat type
    /// arrives wrapped.
    @GetMapping("/fail/wrapped")
    String wrapped() throws ServletException {
      var unusable = new AsyncRequestNotUsableException("write failed", new ClientAbortException(new IOException()));
      throw new ServletException(new HttpMessageNotWritableException("Could not write JSON", unusable));
    }

    /// A real bug, which must keep reaching the catch-all.
    @GetMapping("/fail/server")
    String server() {
      throw new IllegalArgumentException("kaboom");
    }
  }

  /// Handled quietly and never reported — this noise is what filled prod Error Reporting. Nothing is
  /// written back either; the status here is moot since the real connection is already gone.
  @ParameterizedTest
  @ValueSource(strings = { "/fail/rst", "/fail/abort", "/fail/wrapped" })
  void clientDisconnectIsNotReported(String path) throws Exception {
    mvc.perform(get(path)).andExpect(content().string(""));
    verifyNoInteractions(analytics);
  }

  /// The catch-all still owns real faults: generic 500 body, captured to analytics.
  @Test
  void unexpectedExceptionStillReports() throws Exception {
    mvc.perform(get("/fail/server"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.error").value("Internal server error"));
    verify(analytics).captureException(any(IllegalArgumentException.class), eq("rest"), anyMap());
  }
}
