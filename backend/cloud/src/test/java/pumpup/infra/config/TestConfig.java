package pumpup.infra.config;

import module java.base;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import com.google.cloud.storage.Storage;
import com.sun.net.httpserver.HttpServer;
import org.bson.Document;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

import pumpup.controlplane.contract.ControlPlaneApi;
import pumpup.domain.auth.TenantStore;
import pumpup.external.KnockService;
import pumpup.external.PosthogService;
import pumpup.external.TurnstileService;
import pumpup.infra.blob.InMemoryObjectStore;

/// Test-only Spring config: drops the slot-scoped Mongo test DB before each context boots — migrations rerun
/// from scratch — and pins a fixed `Clock` so time-relative test data and assertions don't skew.
@Slf4j
@TestConfiguration
@Order(Ordered.HIGHEST_PRECEDENCE) // Ensure this loads after main config
public class TestConfig {

  /// Logs at construction, so a missing override is easy to tell from a config that never loaded.
  public TestConfig() {
    log.info("TestConfig constructor called");
  }

  //  @Bean
  //  public ApplicationRunner testDatabaseInitializer(MongoTemplate template) {
  //    return args -> {
  //      template.getDb().drop();
  //      //mongock.execute();
  //    };
  //  }

  //  /// drop the DB, runs before Mongock migrations do
  //  @Bean
  //  public Object testDatabaseInitializer(MongoTemplate template) {
  //    template.getDb().drop();
  //    return new Object(); // Dummy object
  //  }

  /// The docs index every assistant prompt holds in the suite, served locally so no test reaches the docs site.
  public static final String DOCS_INDEX = "- [Manage secrets](https://docs.pumpup.com/connections/secrets.md): Store API keys.";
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
    var testTime = Instant.parse("2024-01-15T10:00:00Z");
    return Clock.fixed(testTime, ZoneOffset.UTC);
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

  /// The suite's Control Plane API client: a Mockito mock, stubbed per test and reset by [pumpup.BaseIntegrationTest].
  @Bean
  @Primary
  public ControlPlaneApi testControlPlaneApi() {
    return Mockito.mock(ControlPlaneApi.class);
  }

  /// The suite's object store: in memory, so tests skip the GCS round trip. A test that needs the real bucket
  /// sets `app.test.real-gcs=true`, which costs it a context of its own.
  @Bean
  @Primary
  @ConditionalOnProperty(name = "app.test.real-gcs", havingValue = "false", matchIfMissing = true)
  public InMemoryObjectStore inMemoryObjectStore(@Lazy Storage storage, String defaultBucketName) {
    return new InMemoryObjectStore(storage, defaultBucketName);
  }

  /// The suite's Knock: a bare mock, so no listener notifies anyone and no client is built.
  @Bean
  @Primary
  public KnockService knockService() {
    return Mockito.mock(KnockService.class);
  }

  /// The suite's Turnstile: a bare mock, so no check reaches Cloudflare; a test stubs `verify`.
  @Bean
  @Primary
  public TurnstileService turnstileService() {
    return Mockito.mock(TurnstileService.class);
  }

  /// The suite's PostHog: a bare mock, so nothing is captured.
  @Bean
  @Primary
  public PosthogService posthogService() {
    return Mockito.mock(PosthogService.class);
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

    /// Deletes every document in every non-system collection, leaving each test method starting from an
    /// empty slot DB.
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
