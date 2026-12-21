package pumpup.io.rpc;

import module java.base;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import pumpup.BaseIntegrationTest;
import pumpup.Backend;
import pumpup.core.agent.RunAgentServiceTest;
import pumpup.core.agent.RunAgentServiceTest.ScriptedChatModel;
import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.external.GitHubSkills;
import pumpup.infra.auth.AuthUtils;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/// Real-HTTP e2e for `assistant.*`: a send streams its tool lines then the reply or a failure, and the history holds
/// the turn.
// auth chain and seeding as HitlEndpointTest; the scripted model stands in for Gemini
@SpringBootTest(classes = Backend.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.ssl.enabled=false" })
@Import({ HitlEndpointTest.TestBeans.class, RunAgentServiceTest.ScriptedModel.class })
class AssistantEndpointTest extends BaseIntegrationTest {

  @Value("${local.server.port}")
  private int port;

  private static final HttpClient http = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).build();

  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  ScriptedChatModel model;
  // the Pump Up skills are on by default; a turn must not download them
  @MockitoBean
  GitHubSkills gitHubSkills;

  private Tenant tenant;
  private Project project;

  /// The owner as the server-side caller, their project, and the scripted model's queues cleared.
  @BeforeEach
  void setUp() throws IOException {
    tenant = authAsAgent();
    User user = userRepository.save(User.create("user_ext", "jane@example.com", "Jane Doe"));
    HitlEndpointTest.TestBeans.AUTH.set(AuthUtils.getAuthFromUser(user, tenant));
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, user.id()));
    model.prompts.clear();
    model.replies.clear();
    model.failures.set(0);
    doThrow(new IOException("offline")).when(gitHubSkills).findRepo(anyString(), anyString(), any());
  }

  /// A send with one tool call streams `ToolCalled` then `Replied` and ends; the history then holds the message,
  /// the call and the reply.
  @Test
  void sendStreamsToolLinesThenTheReply() {
    model.replies.add(RunAgentServiceTest.mkToolCall("listRuns", "{\"reason\":\"Reading the runs\"}"));
    model.replies.add(new AssistantMessage("It runs ops."));

    assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
      // the stream closes once the reply is sent
      var events = doSend("What does it do?");
      assertThat(events).hasSize(2);
      assertThat((String) JsonPath.read(events.get(0), "$.type")).isEqualTo("ToolCalled");
      assertThat((String) JsonPath.read(events.get(0), "$.name")).isEqualTo("listRuns");
      assertThat((String) JsonPath.read(events.get(0), "$.reason")).isEqualTo("Reading the runs");
      assertThat((String) JsonPath.read(events.get(1), "$.type")).isEqualTo("Replied");
      assertThat((String) JsonPath.read(events.get(1), "$.text")).isEqualTo("It runs ops.");

      var historyInput = "{\"projectId\":\"%s\"}".formatted(project.id());
      var historyReq = HttpRequest.newBuilder(uri("/rpc/assistant.history?input=%s".formatted(urlEncode(historyInput))))
          .GET().build();
      var history = http.send(historyReq, HttpResponse.BodyHandlers.ofString());
      assertThat(history.statusCode()).as("body: %s", history.body()).isEqualTo(200);
      assertThat(JsonPath.<List<String>> read(history.body(), "$.lines[*].type"))
          .containsExactly("Sent", "ToolCalled", "Replied");
    });
  }

  /// A refused send still streams: one `Failed` line with the reason, then the stream ends.
  @Test
  void aRefusedSendStreamsFailed() {
    User other = userRepository.save(User.create("user_other", "op@example.com", "Op User"));
    HitlEndpointTest.TestBeans.AUTH.set(AuthUtils.getAuthFromUser(other, tenant));

    assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
      var events = doSend("Hi");
      assertThat(events).hasSize(1);
      assertThat((String) JsonPath.read(events.getFirst(), "$.type")).isEqualTo("Failed");
      assertThat(model.prompts).isEmpty();
    });
  }

  /// Open `assistant.send` on the project's chat and read every event's JSON until the stream ends.
  private List<String> doSend(String text) throws Exception {
    var input = "{\"projectId\":\"%s\",\"turnId\":\"%s\",\"text\":\"%s\"}".formatted(project.id(), UUID.randomUUID(),
        text);
    var req = HttpRequest.newBuilder(uri("/rpc/assistant.send")).header("Content-Type", "application/json")
        .header("Accept", "text/event-stream").POST(HttpRequest.BodyPublishers.ofString(input)).build();
    var res = http.send(req, HttpResponse.BodyHandlers.ofLines());
    assertThat(res.statusCode()).isEqualTo(200);
    // keep-alive comments have no data: line
    try (var lines = res.body()) {
      return lines.filter(line -> line.startsWith("data:"))
          .map(line -> line.substring("data:".length()).trim())
          .toList();
    }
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
