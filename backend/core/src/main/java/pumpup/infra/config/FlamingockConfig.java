package pumpup.infra.config;

import lombok.extern.slf4j.Slf4j;

import io.flamingock.store.mongodb.sync.MongoDBSyncAuditStore;
import io.flamingock.targetsystem.mongodb.springdata.MongoDBSpringDataTargetSystem;
import io.flamingock.targetsystem.nontransactional.NonTransactionalTargetSystem;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.data.mongodb.core.MongoTemplate;

/// Wires the Flamingock target system and audit store. SB integration auto-discovers
/// these beans and registers them with the runner; @Change classes resolve `MongoTemplate`
/// from the target system's context.
@Slf4j
@Configuration
public class FlamingockConfig {

  public static final String MONGO_TARGET = "pumpup-mongo";
  public static final String EXTERNAL_TARGET = "external";

  /// Names this target system `pumpup-mongo` and binds it to the app's own `MongoTemplate` — the context
  /// `@Change` classes migrate against. The DEKs exist before any change runs.
  @Bean
  @DependsOn("localClientEncryption")
  public MongoDBSpringDataTargetSystem mongoTargetSystem(MongoTemplate mongoTemplate) {
    return new MongoDBSpringDataTargetSystem(MONGO_TARGET, mongoTemplate);
  }

  /// Names the target system of changes to anything but Mongo (a SaaS API, the local MVStore); they take their
  /// beans from the Spring context.
  @Bean
  public NonTransactionalTargetSystem externalTargetSystem() {
    return new NonTransactionalTargetSystem(EXTERNAL_TARGET);
  }

  /// Audit log lives in the same Mongo instance — Flamingock auto-creates
  /// `flamingockAuditLog` + `flamingockLock` collections.
  @Bean
  public MongoDBSyncAuditStore auditStore(MongoDBSpringDataTargetSystem targetSystem) {
    return MongoDBSyncAuditStore.from(targetSystem);
  }
}
