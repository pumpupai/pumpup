package pumpup.oss.telemetry;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import pumpup.domain.auth.UserRepository;
import pumpup.domain.data.FormRepository;
import pumpup.domain.data.TableRepository;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.run.RunRepository;
import pumpup.infra.config.components.EnvService;
import pumpup.infra.config.properties.LlmProps;
import pumpup.infra.config.properties.LlmProps.LlmProvider;
import pumpup.infra.config.properties.PUConfigProps;
import pumpup.oss.config.OssProps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/// Unit tests for [OssTelemetryService] heartbeat capture, instance-id persistence, and opt-out guards.
class OssTelemetryServiceTest {

  private static EnvService mkEnvService(Path dataPath, String... activeProfiles) {
    var env = new MockEnvironment();
    env.setActiveProfiles(activeProfiles);
    var props = new PUConfigProps(List.of("http://localhost:8080"), "http://localhost:8080", "",
        dataPath.toString(), false, 0, 0, List.of());
    return new EnvService(env, props);
  }

  private static OssProps mkOssProps(boolean telemetryEnabled) {
    return new OssProps(
        new OssProps.Storage("/tmp"),
        new OssProps.Auth("Acme", Duration.ofDays(7)),
        new OssProps.Notifications("noreply@acme.test", "https://hooks.slack.test/abc"),
        new OssProps.Telemetry(telemetryEnabled));
  }

  private static OssTelemetryService mkService(Path dataPath, boolean enabled, RestClient.Builder restBuilder,
      String... activeProfiles) {
    var buildProps = new BuildProperties(mkProperties("version", "0.9.1"));
    var beans = new StaticListableBeanFactory(Map.of("buildProperties", buildProps));

    var userRepo = mock(UserRepository.class);
    when(userRepo.count()).thenReturn(3L);
    var projectRepo = mock(ProjectRepository.class);
    when(projectRepo.count()).thenReturn(2L);
    var agentRepo = mock(AgentRepository.class);
    when(agentRepo.count()).thenReturn(4L);
    var runRepo = mock(RunRepository.class);
    when(runRepo.count()).thenReturn(17L);
    when(runRepo.countCreatedSince(any())).thenReturn(6L);
    var formRepo = mock(FormRepository.class);
    when(formRepo.count()).thenReturn(1L);
    var tableRepo = mock(TableRepository.class);
    when(tableRepo.count()).thenReturn(5L);

    return new OssTelemetryService(
        mkOssProps(enabled),
        new LlmProps(LlmProvider.OPENAI, "sk-test", "https://api.openai.com/v1", "gpt-6.1-terra", "gpt-6.1-terra"),
        mkEnvService(dataPath, activeProfiles),
        beans.getBeanProvider(BuildProperties.class),
        userRepo,
        projectRepo,
        agentRepo,
        runRepo,
        formRepo,
        tableRepo,
        restBuilder);
  }

  private static Properties mkProperties(String key, String value) {
    var props = new Properties();
    props.setProperty(key, value);
    return props;
  }

  @Test
  void sendHeartbeatPostsAnonymousPayloadAndPersistsInstanceId(@TempDir Path tempDir) throws IOException {
    var restBuilder = RestClient.builder();
    var server = MockRestServiceServer.bindTo(restBuilder).build();
    server.expect(requestTo(OssTelemetryService.CAPTURE_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.api_key").value(OssTelemetryService.API_KEY))
        .andExpect(jsonPath("$.event").value(OssTelemetryService.EVENT_NAME))
        .andExpect(jsonPath("$.properties.$process_person_profile").value(true))
        .andExpect(jsonPath("$.properties.version").value("0.9.1"))
        .andExpect(jsonPath("$.properties.llm_provider").value("openai"))
        .andExpect(jsonPath("$.properties.users").value(3))
        .andExpect(jsonPath("$.properties.active_users_24h").value(2))
        .andExpect(jsonPath("$.properties.projects").value(2))
        .andExpect(jsonPath("$.properties.agents").value(4))
        .andExpect(jsonPath("$.properties.runs").value(17))
        .andExpect(jsonPath("$.properties.runs_24h").value(6))
        .andExpect(jsonPath("$.properties.forms").value(1))
        .andExpect(jsonPath("$.properties.tables").value(5))
        .andExpect(jsonPath("$.properties.$set.runs_24h").value(6))
        .andExpect(jsonPath("$.properties.$set.active_users_24h").value(2))
        .andExpect(jsonPath("$.properties.$set_once.first_seen_version").value("0.9.1"))
        .andRespond(withSuccess());

    var service = mkService(tempDir, true, restBuilder);
    var user1 = new ObjectId();
    service.recordActiveUser(user1);
    service.recordActiveUser(user1);
    service.recordActiveUser(new ObjectId());
    service.sendHeartbeat();
    server.verify();

    var idFile = tempDir.resolve(OssTelemetryService.INSTANCE_ID_FILE);
    assertThat(idFile).isRegularFile();
    var persistedId = Files.readString(idFile, StandardCharsets.UTF_8).trim();
    assertThat(UUID.fromString(persistedId)).isNotNull();

    // Second heartbeat reuses the same persisted instance UUID.
    var secondBuilder = RestClient.builder();
    var secondServer = MockRestServiceServer.bindTo(secondBuilder).build();
    secondServer.expect(requestTo(OssTelemetryService.CAPTURE_URL))
        .andExpect(content().string(containsString(persistedId)))
        .andRespond(withSuccess());

    mkService(tempDir, true, secondBuilder).sendHeartbeat();
    secondServer.verify();
  }

  @Test
  void sendHeartbeatSkipsWhenDisabled(@TempDir Path tempDir) {
    var restBuilder = mock(RestClient.Builder.class);
    var service = mkService(tempDir, false, restBuilder);

    service.sendHeartbeat();

    verifyNoInteractions(restBuilder);
    assertThat(tempDir.resolve(OssTelemetryService.INSTANCE_ID_FILE)).doesNotExist();
  }

  @Test
  void sendHeartbeatSkipsInTestMode(@TempDir Path tempDir) {
    var restBuilder = mock(RestClient.Builder.class);
    var service = mkService(tempDir, true, restBuilder, "test");

    service.sendHeartbeat();

    verifyNoInteractions(restBuilder);
  }

  @Test
  void sendHeartbeatSwallowsNetworkErrors(@TempDir Path tempDir) {
    var restBuilder = RestClient.builder();
    var server = MockRestServiceServer.bindTo(restBuilder).build();
    server.expect(requestTo(OssTelemetryService.CAPTURE_URL))
        .andRespond(withServerError());

    var service = mkService(tempDir, true, restBuilder);

    assertThatCode(service::sendHeartbeat).doesNotThrowAnyException();
    server.verify();
  }
}
