package pumpup;

import module java.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springaicommunity.agent.tools.BraveWebSearchTool;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import pumpup.oss.auth.PasswordAuthController.LoginRequest;
import pumpup.oss.auth.PasswordAuthController.LoginResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Smoke test: boots `backend-oss` with zero cloud SDKs, drops the slot-scoped test DB so all
/// Flamingock migrations run from scratch, and verifies health, public config, login, and JWT-authenticated RPC.
@SpringBootTest(classes = Backend.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@Import(OssBootTest.CleanTestDbConfig.class)
@ActiveProfiles("test")
class OssBootTest {

  @TempDir
  static Path tempDir;

  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    var hash = new BCryptPasswordEncoder(4).encode("secret-pass");
    registry.add("users[0].email", () -> "admin@pumpup.local");
    registry.add("users[0].name", () -> "Admin User");
    registry.add("users[0].role", () -> "ADMIN");
    registry.add("users[0].password", () -> hash);
    registry.add("app.core.data-path", () -> tempDir.resolve("data").toString());
    // core's test section sets a key for the live tests; OSS ships with none
    registry.add("app.agent.brave-api-key", () -> "");
  }

  @TestConfiguration
  static class CleanTestDbConfig {
    @Bean
    @Primary
    MongoTemplate mongoTemplate(MongoDatabaseFactory mongoDbFactory, MappingMongoConverter converter) {
      mongoDbFactory.getMongoDatabase().drop();
      converter.setMapKeyDotReplacement("#");
      return new MongoTemplate(mongoDbFactory, converter);
    }
  }

  @LocalServerPort
  private int port;

  @Autowired
  private ApplicationContext context;

  @Autowired
  private ObjectProvider<BraveWebSearchTool> webSearchTool;

  @Test
  void contextBootsAndPasswordLoginAuthenticatesRpc() {
    assertThat(context).isNotNull();
    assertThat(webSearchTool.getIfAvailable()).isNull();
    var client = RestClient.create("http://localhost:%d".formatted(port));

    // Health and public config
    var health = client.get().uri("/actuator/health").retrieve().body(String.class);
    assertThat(health).contains("\"status\":\"UP\"");

    var configResp = client.get().uri("/public/config.json").retrieve().toEntity(String.class);
    assertThat(configResp.getHeaders().getCacheControl()).contains("no-store");
    assertThat(configResp.getBody())
        .contains("\"target\":\"oss\"")
        .contains("\"billing\":false")
        .contains("\"notifications\":false")
        .contains("\"push\":false")
        .doesNotContain("\"oidc\"");

    // Wrong password rejected with 401
    assertThatThrownBy(() -> client.post()
        .uri("/public/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .body(new LoginRequest("admin@pumpup.local", "wrong-pass"))
        .retrieve()
        .toEntity(LoginResponse.class))
        .isInstanceOf(HttpClientErrorException.Unauthorized.class)
        .extracting(e -> ((HttpClientErrorException) e).getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);

    // Valid password returns HS256 JWT with no-store
    var loginResp = client.post()
        .uri("/public/auth/login")
        .contentType(MediaType.APPLICATION_JSON)
        .body(new LoginRequest("admin@pumpup.local", "secret-pass"))
        .retrieve()
        .toEntity(LoginResponse.class);
    assertThat(loginResp.getHeaders().getCacheControl()).contains("no-store");
    var token = Objects.requireNonNull(loginResp.getBody()).token();
    assertThat(token).isNotBlank();

    // Token authenticates an RPC call and resolves ADMIN role
    var infoBody = client.post()
        .uri("/rpc/system.info")
        .header(HttpHeaders.AUTHORIZATION, "Bearer %s".formatted(token))
        .contentType(MediaType.APPLICATION_JSON)
        .body("{}")
        .retrieve()
        .body(String.class);
    assertThat(infoBody)
        .contains("\"email\":\"admin@pumpup.local\"")
        .contains("\"role\":\"ADMIN\"");
  }
}
