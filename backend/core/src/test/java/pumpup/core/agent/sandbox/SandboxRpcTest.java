package pumpup.core.agent.sandbox;

import module java.base;

import com.github.dockerjava.core.DefaultDockerClientConfig;
import com.github.dockerjava.core.DockerClientImpl;
import com.github.dockerjava.httpclient5.ApacheDockerHttpClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springaicommunity.agent.common.exec.ExecSpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.util.unit.DataSize;

import pumpup.Backend;
import pumpup.BaseIntegrationTest;
import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowCap;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.sandbox.SandboxGrants;
import pumpup.infra.config.SandboxConnector;
import pumpup.infra.config.properties.AgentProps;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/// A Python script in the sandbox image reads and writes a table through the test server's sandbox port. Needs a live
/// Docker daemon and `pumpup-sandbox:local` built from this tree (`mise run //:build-local-sandbox`).
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SandboxRpcTest extends BaseIntegrationTest {

  @Autowired
  SandboxGrants grants;
  @Autowired
  SandboxConnector connector;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunService runService;
  @Autowired
  TableService tableService;

  @TempDir(factory = DockerRunExecBackendTest.TargetDirFactory.class)
  Path tmp;
  Project project;
  DockerRunExecBackend backend;

  /// A project with a `Listings` table and one run, and the run's sandbox on the same wiring as `RunAgentService`.
  @BeforeEach
  void setUp() throws IOException {
    var tenant = authAsAgent();
    project = projectRepository.insert(Project.create("Watch hunt", Project.DEFAULT_ICON,
        new ObjectId()));
    var agent = agentRepository.insert(Agent.create(project.id(), "Lister"));
    var run = runService.createRun(agent, "Week 49", RunData.empty(), new Origin.ManualOrigin());
    tableService.createTable(project.id(), "Listings", "", "listing_id");

    var root = Files.createDirectories(tmp.toRealPath().resolve("ws"));
    var scratch = Files.createDirectories(tmp.toRealPath().resolve("scratch"));
    var config = DefaultDockerClientConfig.createDefaultConfigBuilder().build();
    var http = new ApacheDockerHttpClient.Builder().dockerHost(config.getDockerHost()).build();
    var docker = DockerClientImpl.getInstance(config, http);
    var props = new AgentProps.Sandbox("docker", DockerRunExecBackendTest.IMAGE, DataSize.ofMegabytes(512), 1.0, 256,
        "runc", 1, root.toString(), scratch.toString(), DataSize.ofMegabytes(512), DataSize.ofGigabytes(1), 50_000,
        500_000, "host.docker.internal", 0);
    backend = new DockerRunExecBackend(docker, new Semaphore(1), props, mock(AnalyticsService.class),
        new SimpleMeterRegistry(), run.id(), agent.id(), project.id(), AuthUtils.getPrincipal(), root, scratch,
        Map.of(), Set.of(), grants, connector.url());
  }

  /// Upsert, patch with one operation, then find: the script sees its writes, and so does Mongo.
  @Test
  void aScriptWritesAndReadsATable() {
    var script = """
        python3 -c '
        from pumpup import tables
        tables.upsert("Listings", [{"listing_id": "a1", "price": 10}])
        tables.update("Listings", {"a1": tables.AtomicPatch(inc={"views": 1})})
        print(tables.find("Listings").to_dicts())
        '""";

    var result = backend.run(ExecSpec.of(script));

    assertEquals(0, result.exitCode(), result.stderr());
    assertEquals("[{'listing_id': 'a1', 'price': 10, 'views': 1}]\n", result.stdout());
    var table = tableService.findTable(project.id(), "Listings");
    var rows = tableService.findRows(table, new Document(), new Document(), List.of(), null, RowCap.TOOL);
    assertEquals(List.of(new Document("listing_id", "a1").append("price", 10).append("views", 1)), rows);
  }
}
