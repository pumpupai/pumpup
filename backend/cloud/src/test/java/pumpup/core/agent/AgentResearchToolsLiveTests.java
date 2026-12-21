package pumpup.core.agent;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springaicommunity.agent.tools.SmartWebFetchTool;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Project;
import pumpup.domain.project.Agent;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.Run;
import pumpup.io.tasks.DevSeeder;

import static org.junit.jupiter.api.Assertions.*;

/// Live research-tool smoke, gated on `PUMPUP_AI_LIVE_TEST` (see [AgentLiveTestBase]): `WebFetch` called directly
/// on a public page, then real Gemini using search and fetch to research a vendor and record the result on the run.
@EnabledIfEnvironmentVariable(named = "PUMPUP_AI_LIVE_TEST", matches = ".+")
class AgentResearchToolsLiveTests extends AgentLiveTestBase {

  @Autowired
  SmartWebFetchTool webFetchTool;

  /// A fetch answers the prompt from the page's real content, not an unrendered `{content}` template.
  @Test
  void webFetchSummarisesAPublicPage() {
    assertTimeoutPreemptively(Duration.ofMinutes(1), () -> {
      var result = webFetchTool.webFetch("https://example.com", "What is this page for?");
      // page-specific text proves the summariser saw the content, not an unrendered {content} template
      assertTrue(result.toLowerCase().contains("example"), result);
    });
  }

  /// Gemini researches a vendor with search then fetch and records the confirmed site on the run, closing Complete.
  @Test
  void agentResearchesTheVendorAndRecordsTheSite() {
    assertTimeoutPreemptively(Duration.ofMinutes(3), () -> {
      var tenant = authAsAgent();
      var project = projectRepository
          .insert(Project.create("Live", Project.DEFAULT_ICON, new ObjectId()));
      var agent = agentRepository.insert(
          Agent.create(project.id(), "Live vendor check")
              .withInstructions(DevSeeder.VENDOR_CHECK_INSTRUCTIONS));
      var input = new RunData(DevSeeder.VENDOR_CHECK_INPUT, List.of(), "");
      var run = runService.createRun(agent, "Live research smoke", input, new Origin.ManualOrigin());

      var done = runUntil(agent, run.id(), Run.Status.DONE);
      assertNull(done.stopReason(), "closed on the Complete step, not a failure");
      var site = done.working().data().getString("vendorSite");
      assertNotNull(site, "vendorSite recorded: " + done.working().data());
      assertTrue(site.contains("shack15.com"), site);
    });
  }
}
