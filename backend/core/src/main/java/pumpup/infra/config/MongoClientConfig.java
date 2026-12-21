package pumpup.infra.config;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import org.bson.UuidRepresentation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.data.convert.PropertyValueConverterFactory;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.config.AbstractMongoClientConfiguration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions.BigDecimalRepresentation;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions.MongoConverterConfigurationAdapter;

import pumpup.infra.config.components.EnvService;

/// Code-based Mongo config, needed to support various customisations, e.g. CSFLE
@Slf4j
@RequiredArgsConstructor
@Configuration
public class MongoClientConfig extends AbstractMongoClientConfiguration {

  private final ApplicationContext appContext;
  private final EnvService envService;
  private final MongoEncryptionConfig encryptionConfig;

  @Value("${spring.mongodb.uri}")
  private String mongoUri;

  /// Per-worktree in local dev (PU_MONGO_DB), `pumpup` everywhere else. Test mode → slot-scoped `pumpup-test*`.
  @Value("${spring.mongodb.database:pumpup}")
  private String mongoDatabase;

  /// Test mode → per-slot, per-fork `pumpup-test[_dev<slot>][_f<fork>]` so parallel worktrees and surefire forks
  /// don't clobber each other's DB (TestConfig drops the whole DB on context start). Never the live `pumpup`.
  @Override
  protected String getDatabaseName() {
    var slotDb = switch (envService.config.slot()) {
      case int s when s == 0 -> "pumpup-test";
      case int s -> "pumpup-test_dev" + s;
    };
    return switch (envService.config.testFork()) {
      case int _ when !envService.inTestMode() -> mongoDatabase;
      case int f when f == 0 -> slotDb;
      case int f -> "%s_f%d".formatted(slotDb, f);
    };
  }

  /// Maps only `pumpup.domain` for `@Document` entities — nothing outside that package is Mongo-mapped.
  @Override
  protected Collection<String> getMappingBasePackages() {
    return Collections.singleton("pumpup.domain");
  }

  /// Indexes are provisioned once via Flamingock (`_0001__Initial`), not re-synced on every boot.
  @Override
  protected boolean autoIndexCreation() {
    return false;
  }

  /// Spring Data MongoDB 5 dropped the `@Bean` from `AbstractMongoClientConfiguration#mongoClient()`,
  /// so the auto-configured `MongoHealthContributor` no longer matches its `@ConditionalOnBean(MongoClient.class)`.
  /// Re-expose the client as a bean here.
  @Bean
  @Override
  public MongoClient mongoClient() {
    return super.mongoClient();
  }

  /// Standard `MongoTemplate` with `#` dot-replacement for map keys.
  // must stay in this class: it replaces the superclass's `mongoTemplate` bean, which only an overload here can do
  @Bean
  @Primary
  @Profile("!test") // Don't load this bean in test profile
  public MongoTemplate mongoTemplate(MongoDatabaseFactory mongoDbFactory, MappingMongoConverter converter) {
    // mongo doesn't allow `.` in keys, so transparently replace with a #
    // OR converter.preserveMapKeys(true);
    converter.setMapKeyDotReplacement("#");
    return new MongoTemplate(mongoDbFactory, converter);
  }

  /// `BigDecimal` persists as exact `Decimal128`, and property-value converters may resolve as Spring beans
  /// — needed by [MongoEncryptionConfig#encryptingConverter].
  @Override
  protected void configureConverters(MongoConverterConfigurationAdapter adapter) {
    adapter.bigDecimal(BigDecimalRepresentation.DECIMAL128);
    adapter.registerPropertyValueConverterFactory(
        PropertyValueConverterFactory.beanFactoryAware(appContext));
  }

  /// Connection settings shared by the app's Mongo client and the vault's key-vault client; a bean so
  /// [MongoEncryptionConfig] can take them.
  @Bean
  @Override
  public MongoClientSettings mongoClientSettings() {
    var autoEncryptionSettings = encryptionConfig.mkAutoEncryptionSettings();

    var settings = MongoClientSettings.builder()
        .uuidRepresentation(UuidRepresentation.STANDARD)
        .applicationName("pumpup")
        .applyConnectionString(new ConnectionString(mongoUri))
        .autoEncryptionSettings(autoEncryptionSettings)
        .build();

    return settings;
  }

}
