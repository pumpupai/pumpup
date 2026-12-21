package pumpup.core.summary;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import gg.jte.generated.precompiled.Templates;
import org.bson.types.ObjectId;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectTypes.Summary;
import pumpup.external.AppEvents.AgentChanged;
import pumpup.external.AppEvents.ProjectChanged;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static pumpup.common.Utils.mkPath;

/// The Playbook summaries of a project and its agents, written by flash-lite from the stored definitions.
@Slf4j
@Service
@RequiredArgsConstructor
public class SummaryService {

  @Lazy
  @Qualifier("summaryClient")
  private final ChatClient summaryClient;
  private final ProjectRepository projectRepository;
  private final AgentRepository agentRepository;
  private final MongoTemplate mongoTemplate;
  private final Templates templates;
  private final ApplicationEventPublisher publisher;

  /// Write the summary of each of the project's agents that is stale, then the project's when it is stale; a failed
  /// call
  /// leaves that summary stale for the next refresh.
  public void refresh(ObjectId projectId) {
    var project = projectRepository.findByIdThrow(projectId);
    var loaded = agentRepository.findByProjectId(projectId);
    // agents first: the project's prompt reads their summaries
    var agents = loaded.stream().map(agent -> refreshAgent(project, agent)).toList();
    var versionKey = hashProjectVersionKey(project, agents);
    if (project.summary().versionKey() != versionKey)
      writeProjectSummary(project, agents, versionKey);
  }

  /// `agent` with its summary, written afresh when its definition moved since the last one.
  private Agent refreshAgent(Project project, Agent agent) {
    return agent.summary().versionKey() == agent.version() ? agent : writeAgentSummary(project, agent);
  }

  /// `agent` with a new summary of its current version, saved; unchanged when the call fails.
  private Agent writeAgentSummary(Project project, Agent agent) {
    var prompt = templates.promptsSummaryAgent(project, agent).render();
    return callModel(prompt).map(text -> {
      var summary = new Summary(text, agent.version());
      // a targeted set: a load-and-save would race the chat's own writes, and must not move the version
      var update = Update.update(mkPath(Agent::summary), summary);
      mongoTemplate.updateFirst(query(where(Agent::id).is(agent.id())), update, Agent.class);
      publisher.publishEvent(new AgentChanged(agent.id()));
      return agent.withSummary(summary);
    }).orElse(agent);
  }

  /// The project's summary, written from its instructions and its agents' summaries and saved with `versionKey`.
  private void writeProjectSummary(Project project, List<Agent> agents, int versionKey) {
    var prompt = templates.promptsSummaryProject(project, agents).render();
    callModel(prompt).ifPresent(text -> {
      var summary = new Summary(text, versionKey);
      var update = Update.update(mkPath(Project::summary), summary);
      mongoTemplate.updateFirst(query(where(Project::id).is(project.id())), update, Project.class);
      publisher.publishEvent(new ProjectChanged(project.id()));
    });
  }

  /// The project summary's version key: a hash of the project's version and each agent's id, version and summary, so
  /// an edit,
  /// a new or deleted agent, or a newly written agent summary makes it stale.
  static int hashProjectVersionKey(Project project, List<Agent> agents) {
    // hex ids and texts: their hash codes are fixed by the JDK, so the key holds across restarts
    var parts = agents.stream()
        .sorted(Comparator.comparing(Agent::id))
        .map(a -> Objects.hash(a.id().toHexString(), a.version(), a.summary().text()))
        .toList();
    return Objects.hash(project.version(), parts);
  }

  /// The model's reply to `prompt`, stripped; empty when the call fails.
  private Optional<String> callModel(String prompt) {
    try {
      var text = summaryClient.prompt().user(prompt).call().content();
      return Optional.ofNullable(text).map(String::strip);
    } catch (RuntimeException e) {
      log.warn("Playbook summary call failed", e);
      return Optional.empty();
    }
  }
}
