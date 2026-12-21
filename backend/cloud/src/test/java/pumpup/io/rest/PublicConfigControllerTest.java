package pumpup.io.rest;

import module java.base;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import pumpup.BaseIntegrationTest;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/// Unauthenticated `GET /public/config.json` on the cloud backend.
@AutoConfigureMockMvc
class PublicConfigControllerTest extends BaseIntegrationTest {

  @Autowired
  MockMvc mvc;

  @Test
  void servesCloudPublicConfigWithNoStore() throws Exception {
    mvc.perform(get("/public/config.json"))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", containsString("no-store")))
        .andExpect(jsonPath("$.target").value("cloud"))
        .andExpect(jsonPath("$.features.billing").value(true))
        .andExpect(jsonPath("$.features.notifications").value(true))
        .andExpect(jsonPath("$.features.push").value(true));
  }
}
