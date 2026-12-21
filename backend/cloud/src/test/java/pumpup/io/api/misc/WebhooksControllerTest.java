package pumpup.io.api.misc;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import pumpup.BaseIntegrationTest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// HTTP wiring of `/webhooks/slack` on the cloud backend (Clerk, Stripe, and Metronome webhooks live on Control Plane).
@AutoConfigureMockMvc
class WebhooksControllerTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;

  @Test
  void slackInteractivityIsAckedWithNoContent() throws Exception {
    mvc.perform(post("/webhooks/slack").content("payload=%7B%7D"))
        .andExpect(status().isNoContent());
  }
}
