package pumpup.io.rpc;

import module java.base;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import pumpup.BaseIntegrationTest;
import pumpup.Backend;
import pumpup.core.hitl.EventIngestService;
import pumpup.core.live.NudgeService;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.auth.User;
import pumpup.infra.auth.AuthUtils;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/// Real-HTTP e2e for `live.watch`: an authenticated stream carries the tenant's nudges, and a client disconnect
/// frees the parked procedure (the keep-alive write fails → interrupt → unregister).
// auth chain and seeding as HitlEndpointTest; a tight keep-alive so the disconnect lands inside the test budget
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.ssl.enabled=false", "jrpc.sse-keep-alive-interval=PT0.2S" })
@Import(HitlEndpointTest.TestBeans.class)
class LiveEndpointTest extends BaseIntegrationTest {

  @Value("${local.server.port}")
  private int port;

  private static final HttpClient http = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).build();

  @Autowired
  NudgeService nudgeService;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunService runService;
  @Autowired
  EventIngestService eventIngestService;

  private Tenant tenant;
  private Agent demo;

  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
    User user = userRepository.save(User.create("user_ext", "jane@example.com", "Jane Doe"));
    HitlEndpointTest.TestBeans.AUTH.set(AuthUtils.getAuthFromUser(user, tenant));
    var project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, user.id()));
    demo = agentRepository.insert(Agent.create(project.id(), "Demo"));
  }

  /// Open the stream, record a note, read the `Run` nudge for that run; close the stream and watch the
  /// subscriber count drop to zero.
  @Test
  void streamsARunNudgeAndFreesTheSubscriberOnDisconnect() {
    assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
      // the preemptive timeout runs the body on its own thread — no inherited principal
      setAgentAuth(tenant);
      var run = runService.createRun(demo, "Case", RunData.empty(), new Origin.ManualOrigin());
      var req = HttpRequest.newBuilder(uri("/rpc/live.watch")).header("Content-Type", "application/json")
          .header("Accept", "text/event-stream").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
      var res = http.send(req, HttpResponse.BodyHandlers.ofLines());
      assertThat(res.statusCode()).isEqualTo(200);

      try (var lines = res.body()) {
        awaitSubscribers(1);
        eventIngestService.ingest(demo, run.id(), Types.Actor.HUMAN, new Payload.Note("hi", false), null);
        // keep-alive comments have no data: line; the first payload is this run's nudge
        var nudge = lines.filter(line -> line.startsWith("data:")).findFirst().orElseThrow()
            .substring("data:".length()).trim();
        assertThat((String) JsonPath.read(nudge, "$.type")).isEqualTo("Run");
        assertThat((String) JsonPath.read(nudge, "$.agentId")).isEqualTo(demo.id().toHexString());
        assertThat((String) JsonPath.read(nudge, "$.runId")).isEqualTo(run.id().toHexString());
      }
      awaitSubscribers(0);
    });
  }

  /// Cloud regression: the GFE multiplexes every client over pooled h2c connections, so a stream a browser
  /// dropped (RST_STREAM) is torn down next to unrelated in-flight requests — none of them may 500.
  @Test
  void aDroppedStreamLeavesConcurrentRequestsUntouched() {
    assertTimeoutPreemptively(Duration.ofSeconds(120), () -> {
      var h2 = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build();
      var bad = new ConcurrentLinkedQueue<String>();
      var total = new AtomicInteger();
      for (int round = 0; round < 3; round++) {
        var req = HttpRequest.newBuilder(uri("/rpc/live.watch")).header("Content-Type", "application/json")
            .header("Accept", "text/event-stream").POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        var res = h2.send(req, HttpResponse.BodyHandlers.ofLines());
        assertThat(res.version()).isEqualTo(HttpClient.Version.HTTP_2);
        assertThat(res.statusCode()).isEqualTo(200);
        awaitSubscribers(1);
        // RST_STREAM — the procedure stays parked until its next keep-alive write fails
        res.body().close();
        // 8 clients hammer the same connection through the tick
        var deadline = Instant.now().plusMillis(1500);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
          for (int i = 0; i < 8; i++) {
            var path = i % 2 == 0 ? "/actuator/health/readiness"
                : "/rpc/projects.list?input=" + urlEncode("{}");
            pool.submit(() -> {
              while (Instant.now().isBefore(deadline)) {
                var r = get(h2, path);
                total.incrementAndGet();
                if (!r.startsWith("200 "))
                  bad.add(r);
              }
            });
          }
        }
        awaitSubscribers(0);
      }
      assertThat(total.get()).isPositive();
      assertThat(bad).isEmpty();
    });
  }

  /// One GET on the shared h2 connection — `"<status> <body length> <path>"` so a bodiless reply is visible too.
  private String get(HttpClient h2, String path) {
    try {
      var req = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10)).GET().build();
      var res = h2.send(req, HttpResponse.BodyHandlers.ofString());
      return "%d %d %s".formatted(res.statusCode(), res.body().length(), path);
    } catch (Exception ex) {
      return "EXC %s %s".formatted(ex, path);
    }
  }

  /// Poll until the tenant has `n` open streams — registration and teardown happen off the request thread.
  private void awaitSubscribers(int n) throws InterruptedException {
    while (nudgeService.countSubscribers() != n)
      Thread.sleep(50);
  }

  /// A path on this run's random test port.
  private URI uri(String path) {
    return URI.create("http://localhost:%d%s".formatted(port, path));
  }

  /// URL-encodes a JSON string for use as a query parameter.
  private static String urlEncode(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8);
  }
}
