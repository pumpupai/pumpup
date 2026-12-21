package pumpup.core.summary;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import pumpup.BaseIntegrationTest;
import pumpup.core.agent.RunAgentServiceTest.ScriptedChatModel;
import pumpup.core.agent.RunAgentServiceTest.ScriptedModel;
import pumpup.domain.project.*;
import pumpup.domain.auth.Tenant;

import static org.assertj.core.api.Assertions.assertThat;

@Import(ScriptedModel.class)
class SummaryServiceTest extends BaseIntegrationTest {

  @Autowired
  SummaryService summaryService;
  @Autowired
  ScriptedChatModel model;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;

  private Project project;
  private Agent intake;
  private Agent filing;

  /// A fresh project with two agents, no summaries yet, and the scripted model's queues cleared.
  @BeforeEach
  void setUp() {
    Tenant tenant = authAsAgent();
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
    project = projectRepository
        .insert(Project.create("Invoices", Project.DEFAULT_ICON, new ObjectId()));
    intake = agentRepository.insert(Agent.create(project.id(), "Intake"));
    filing = agentRepository.insert(Agent.create(project.id(), "Filing"));
  }

  @Test
  void writesEachAgentThenTheProjectWithoutMovingVersions() {
    model.replies.addAll(List.of(new AssistantMessage(" Reads invoices. "), new AssistantMessage("Files them."),
        new AssistantMessage("Handles invoices.")));

    summaryService.refresh(project.id());

    var agents = List.of(agentRepository.findByIdThrow(intake.id()), agentRepository.findByIdThrow(filing.id()));
    assertThat(agents).extracting(a -> a.summary().text())
        .containsExactlyInAnyOrder("Reads invoices.", "Files them.");
    assertThat(agents).allSatisfy(a -> {
      assertThat(a.version()).isEqualTo(1);
      assertThat(a.summary().versionKey()).isEqualTo(1);
    });
    var stored = projectRepository.findByIdThrow(project.id());
    assertThat(stored.summary().text()).isEqualTo("Handles invoices.");
    assertThat(stored.version()).isEqualTo(project.version());
    // the project's prompt reads the agents' new summaries
    assertThat(model.prompts.getLast().getContents()).contains("Reads invoices.", "Files them.");
  }

  @Test
  void skipsSummariesThatAreUpToDate() {
    summaryService.refresh(project.id());
    model.prompts.clear();

    summaryService.refresh(project.id());

    assertThat(model.prompts).isEmpty();
  }

  @Test
  void rewritesAnEditedAgentAndTheProject() {
    summaryService.refresh(project.id());
    model.prompts.clear();
    agentService.updateAgent(intake.id(), "Invoice intake", null, List.of(), List.of());

    summaryService.refresh(project.id());

    assertThat(model.prompts).hasSize(2);
    assertThat(model.prompts.getFirst().getContents()).contains("Invoice intake");
    assertThat(agentRepository.findByIdThrow(intake.id()).summary().versionKey()).isEqualTo(2);
  }

  @Test
  void deletingAnAgentMakesOnlyTheProjectStale() {
    summaryService.refresh(project.id());
    model.prompts.clear();
    agentRepository.deleteById(filing.id());

    summaryService.refresh(project.id());

    assertThat(model.prompts).hasSize(1);
    assertThat(model.prompts.getFirst().getContents()).doesNotContain("Filing");
  }

  @Test
  void aFailedCallLeavesTheSummaryForTheNextRefresh() {
    model.failures.set(3);

    summaryService.refresh(project.id());

    assertThat(agentRepository.findByIdThrow(intake.id()).summary()).isEqualTo(ProjectTypes.Summary.NONE);
    assertThat(projectRepository.findByIdThrow(project.id()).summary()).isEqualTo(ProjectTypes.Summary.NONE);

    summaryService.refresh(project.id());

    assertThat(agentRepository.findByIdThrow(intake.id()).summary().text()).isEqualTo("done");
    assertThat(projectRepository.findByIdThrow(project.id()).summary().text()).isEqualTo("done");
  }
}
