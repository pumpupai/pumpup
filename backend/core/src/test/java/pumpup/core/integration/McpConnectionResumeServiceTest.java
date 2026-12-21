package pumpup.core.integration;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import pumpup.BaseIntegrationTest;
import pumpup.core.hitl.EventIngestService;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnection.ConnectionStatus;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.external.AppEvents.McpConnectionActivated;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (real Mongo, run loop off) for the reconnect's auto-resume: it resumes only the runs the system
/// stopped, and only in projects whose bound connections are all `ACTIVE`.
class McpConnectionResumeServiceTest extends BaseIntegrationTest {

  @Autowired
  McpConnectionResumeService resumeService;
  @Autowired
  EventIngestService ingest;
  @Autowired
  RunService runService;
  @Autowired
  McpConnectionRepository mcpConnections;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;

  /// Gmail comes back: the flagged run of the project that binds only Gmail resumes; a run a person cancelled there,
  /// and the flagged run of a project that also binds a still-unauthorized Notion, stay stopped.
  @Test
  void activationResumesTheFlaggedRunsOfAnAllActiveProject() {
    var tenant = authAsAgent();
    var gmail = mkConnection(tenant.id(), "gmail", ConnectionStatus.REAUTH_REQUIRED);
    var notion = mkConnection(tenant.id(), "notion", ConnectionStatus.REAUTH_REQUIRED);
    var ready = mkAgent(tenant.id(), "Ready", Set.of(gmail.id()));
    var blocked = mkAgent(tenant.id(), "Blocked", Set.of(gmail.id(), notion.id()));
    var flagged = mkRun(ready);
    var cancelled = mkRun(ready);
    var stillUnauthorized = mkRun(blocked);
    ingest.stopForConnection(flagged, List.of(gmail));
    ingest.stopRun(cancelled, Run.Status.CANCELLED, "Not needed");
    ingest.stopForConnection(stillUnauthorized, List.of(gmail, notion));

    var active = mcpConnections.save(gmail.withStatus(ConnectionStatus.ACTIVE));
    resumeService.onMcpConnectionActivated(new McpConnectionActivated(active));

    // the listener is async and resumes in one pass, so the others are settled once the flagged run resumes
    var resumed = awaitResumed(flagged);
    assertEquals(Run.Status.RUNNING, resumed.status());
    assertEquals(Run.Status.CANCELLED, runRepository.findByIdThrow(cancelled).status());
    var waiting = runRepository.findByIdThrow(stillUnauthorized);
    assertEquals(Run.Status.CANCELLED, waiting.status());
    assertTrue(waiting.autoResume());
  }

  /// A run that can't resume (here: already running again) is skipped, and the project's other flagged run
  /// still resumes.
  @Test
  void aFailedResumeDoesNotStopTheRest() {
    var tenant = authAsAgent();
    var gmail = mkConnection(tenant.id(), "gmail", ConnectionStatus.REAUTH_REQUIRED);
    var ready = mkAgent(tenant.id(), "Ready", Set.of(gmail.id()));
    var raced = mkRun(ready);
    var flagged = mkRun(ready);
    ingest.stopForConnection(raced, List.of(gmail));
    ingest.stopForConnection(flagged, List.of(gmail));
    // another listener resumed it first, but this one read it while still flagged
    runRepository.updateById(raced, r -> r.withStatus(Run.Status.RUNNING));

    var active = mcpConnections.save(gmail.withStatus(ConnectionStatus.ACTIVE));
    resumeService.onMcpConnectionActivated(new McpConnectionActivated(active));

    assertEquals(Run.Status.RUNNING, awaitResumed(flagged).status());
  }

  /// A connection in `status`, owned by the test tenant.
  private McpConnection mkConnection(ObjectId tenant, String label, ConnectionStatus status) {
    var connection = McpConnection.createWithOAuth(label, null, "https://mcp.example.com/mcp", tenant);
    return mcpConnections.insert(connection.withStatus(status));
  }

  /// An agent on a fresh project `name` bound to `connections`.
  private Agent mkAgent(ObjectId tenant, String name, Set<ObjectId> connections) {
    var bound = Project.create(name, Project.DEFAULT_ICON, new ObjectId()).withMcpConnections(connections);
    var project = projectRepository.insert(bound);
    return agentRepository.insert(Agent.create(project.id(), name));
  }

  /// A fresh manual run on `agent`.
  private ObjectId mkRun(Agent agent) {
    return runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin()).id();
  }

  /// Poll until the run's auto-resume mark is cleared.
  private Run awaitResumed(ObjectId runId) {
    return assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
      while (true) {
        var run = runRepository.findByIdThrow(runId);
        if (!run.autoResume())
          return run;
        Thread.sleep(25);
      }
    });
  }
}
