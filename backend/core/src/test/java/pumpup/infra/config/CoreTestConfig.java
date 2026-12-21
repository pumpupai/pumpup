package pumpup.infra.config;

import module java.base;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import com.sun.net.httpserver.HttpServer;
import org.bson.Document;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

import pumpup.core.billing.BillingOperations;
import pumpup.domain.auth.TenantStore;
import pumpup.external.AnalyticsService;
import pumpup.external.NotificationService;
import pumpup.external.TurnstileService;
import pumpup.infra.ai.AiModelProvider;
import pumpup.infra.ai.GeminiModelProvider;
import pumpup.infra.ai.TurnTracer;
import pumpup.infra.auth.ApiKeyVerifier;
import pumpup.infra.auth.OrgDirectory;
import pumpup.infra.auth.SpaAuthConfigurer;
import pumpup.infra.blob.InMemoryObjectStore;
import pumpup.infra.blob.ObjectStore;
import pumpup.io.rest.PublicConfigProvider;

/// Core test-only Spring config: drops the slot-scoped Mongo test DB before each context boots, pins a fixed
/// `Clock`, and supplies lightweight mocks/in-memory implementations for every cloud SPI with zero vendor deps.
@Slf4j
@TestConfiguration
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CoreTestConfig {

  /// The docs index every assistant prompt holds in the suite, served locally so no test reaches the docs site.
  public static final String DOCS_INDEX = "- [Manage secrets](https://help.pumpup.com/connections/secrets.md): Store API keys.";
  private static final HttpServer DOCS_SERVER = startDocsServer();

  /// Points the assistant's docs index at [#DOCS_SERVER].
  @Bean
  public DynamicPropertyRegistrar docsIndexUrl() {
    var url = "http://127.0.0.1:%d/llms.txt".formatted(DOCS_SERVER.getAddress().getPort());
    return registry -> registry.add("app.assistant.docs-index-url", () -> url);
  }

  /// A loopback server answering [#DOCS_INDEX] as text, for the JVM's life.
  @SneakyThrows
  private static HttpServer startDocsServer() {
    var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext("/llms.txt", exchange -> {
      var body = DOCS_INDEX.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
    server.start();
    return server;
  }

  /// Fixed clock — 2024-01-15T10:00:00Z UTC — so time-relative test data and assertions never skew between runs.
  @Bean
  @Primary
  public Clock testClock() {
    return Clock.fixed(Instant.parse("2024-01-15T10:00:00Z"), ZoneOffset.UTC);
  }

  /// `MongoTemplate` that drops the slot's test DB first, so Flamingock migrations rebuild it
  /// from scratch on every context boot.
  @Bean
  @Primary
  public MongoTemplate mongoTemplate(MongoDatabaseFactory mongoDbFactory, MappingMongoConverter converter) {
    mongoDbFactory.getMongoDatabase().drop();
    converter.setMapKeyDotReplacement("#");
    return new MongoTemplate(mongoDbFactory, converter);
  }

  @Bean
  public BuildProperties buildProperties() {
    var props = new Properties();
    props.setProperty("version", "0.0.0-test");
    props.setProperty("build.number", "0");
    return new BuildProperties(props);
  }

  @Bean
  public GitProperties gitProperties() {
    var props = new Properties();
    props.setProperty("commit.id.abbrev", "test");
    return new GitProperties(props);
  }

  @Bean
  @Primary
  public ObjectStore inMemoryObjectStore() {
    return new InMemoryObjectStore();
  }

  @Bean
  @Primary
  public BillingOperations billingOperations() {
    return Mockito.mock(BillingOperations.class);
  }

  @Bean
  @Primary
  public AnalyticsService analyticsService() {
    return Mockito.mock(AnalyticsService.class);
  }

  @Bean
  @Primary
  public NotificationService notificationService() {
    return Mockito.mock(NotificationService.class);
  }

  @Bean
  @Primary
  public OrgDirectory orgDirectory() {
    return Mockito.mock(OrgDirectory.class);
  }

  @Bean
  @Primary
  public ApiKeyVerifier apiKeyVerifier() {
    return Mockito.mock(ApiKeyVerifier.class);
  }

  @Bean
  @Primary
  public SpaAuthConfigurer spaAuthConfigurer() {
    var decoder = Mockito.mock(JwtDecoder.class);
    return new SpaAuthConfigurer() {
      @Override
      public JwtDecoder spaJwtDecoder() {
        return decoder;
      }

      @Override
      public Converter<Jwt, AbstractAuthenticationToken> spaJwtAuthenticationConverter() {
        return jwt -> {
          throw new UnsupportedOperationException("JWT auth not configured in core test suite");
        };
      }
    };
  }

  @Bean
  @Primary
  public PublicConfigProvider publicConfigProvider() {
    return () -> new PublicConfigProvider.PublicConfig("test",
        new PublicConfigProvider.Features(false, false, false));
  }

  @Bean
  public ChatModel chatModel() {
    return Mockito.mock(ChatModel.class);
  }

  @Bean
  @Primary
  public AiModelProvider aiModelProvider() {
    return new GeminiModelProvider("gemini-2.5-flash");
  }

  @Bean
  @Primary
  public TurnstileService turnstileService() {
    return Mockito.mock(TurnstileService.class);
  }

  @Bean
  @Primary
  public TurnTracer turnTracer() {
    return Mockito.mock(TurnTracer.class);
  }

  /// Wipes every non-system collection before each test method, so fixtures from an earlier test never leak
  /// into the next one sharing this context.
  public static class MongoTestCleanupListener extends AbstractTestExecutionListener {

    /// Runs ahead of the security-context listener (order 9000), so collections clear before the next test's
    /// auth state is set up.
    @Override
    public int getOrder() {
      return 9000;
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
      var ctx = testContext.getApplicationContext();
      var mongoTemplate = ctx.getBean(MongoTemplate.class);
      mongoTemplate.getCollectionNames().forEach(name -> {
        if (!name.startsWith("system.")) {
          mongoTemplate.getCollection(name).deleteMany(new Document());
        }
      });
      ctx.getBean(TenantStore.class).evict();
    }
  }
}
