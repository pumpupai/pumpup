package pumpup.infra.config;

import module java.base;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.config.EnableMongoAuditing;
import org.springframework.data.mongodb.core.mapping.event.ValidatingEntityCallback;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

/// How the app uses Mongo: repositories, transactions, validation and auditing. The client and the
/// tenant-scoped template are in [MongoClientConfig], CSFLE in [MongoEncryptionConfig].
@EnableMongoRepositories(basePackages = "pumpup.domain", considerNestedRepositories = true
//  repositoryBaseClass = CustomRepositoryImpl.class
)
@EnableMongoAuditing(dateTimeProviderRef = "auditingDateTimeProvider")
@EnableTransactionManagement
@Configuration
public class MongoDataConfig {

  /// Backs `@Transactional` methods needing multi-document atomicity, e.g. `EventIngestService.recordAndApply`.
  @Bean
  public MongoTransactionManager transactionManager(MongoDatabaseFactory dbFactory) {
    return new MongoTransactionManager(dbFactory);
  }

  // validation
  //  @Bean
  //  public ValidatingMongoEventListener validatingMongoEventListener(LocalValidatorFactoryBean validator) {
  //    return new ValidatingMongoEventListener(validator);
  //  }

  /// Exposes Bean Validation as a Spring `Validator`, shared by [#validatingEntityCallback].
  @Bean
  public LocalValidatorFactoryBean validator() {
    return new LocalValidatorFactoryBean();
  }

  /// Runs Jakarta validation on every Mongo `save`/`insert` — the backstop for writes that skip the IO
  /// boundary (seeders, tests, direct repo calls).
  @Bean
  public ValidatingEntityCallback validatingEntityCallback(LocalValidatorFactoryBean validator) {
    return new ValidatingEntityCallback(validator);
  }

  /// Auditing time from the app clock (fixed under test) — drives every `@CreatedDate` /
  /// `@LastModifiedDate`, including `Event.timestamp`.
  @Bean
  public DateTimeProvider auditingDateTimeProvider(Clock clock) {
    // cut to milliseconds, which is what Mongo stores, so a saved entity equals its read-back
    return () -> Optional.of(clock.instant().truncatedTo(ChronoUnit.MILLIS));
  }

}
