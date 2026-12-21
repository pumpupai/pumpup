package pumpup.infra.migration;

import module java.base;
import lombok.extern.slf4j.Slf4j;

import io.flamingock.api.annotations.Apply;
import io.flamingock.api.annotations.Change;
import io.flamingock.api.annotations.Rollback;
import io.flamingock.api.annotations.TargetSystem;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Collation;
import org.springframework.data.mongodb.core.query.Criteria;

import pumpup.domain.auth.Tenant;
import pumpup.domain.auth.User;
import pumpup.domain.data.Form;
import pumpup.domain.data.Table;
import pumpup.domain.data.TableRow;
import pumpup.domain.data.Upload;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.Secret;
import pumpup.domain.project.Agent;
import pumpup.domain.project.Project;
import pumpup.domain.run.Event;
import pumpup.domain.run.Run;
import pumpup.infra.ai.MongoSessionRepository;
import pumpup.infra.config.FlamingockConfig;

/// The single owner of every index in the system — `autoIndexCreation` is off, so this is the only place
/// an index gets created; add or alter one here, never via `@Indexed`/`@CompoundIndex`.
/// `transactional = false`: createIndex is DDL, which Mongo can't run inside a transaction (even on a
/// replica set). Future data-mutating `@Change` classes can leave the default `transactional = true`.
@Slf4j
@TargetSystem(id = FlamingockConfig.MONGO_TARGET)
@Change(id = "pu-001-initial", author = "pumpup", transactional = false)
public class _0001__Initial {

  /// Creates every single-tenant index in the system, grouped by the collection and the query each one serves.
  @Apply
  public void apply(MongoTemplate mongoTemplate) {
    // tenant: external org id uniqueness
    mongoTemplate.indexOps(Tenant.class).createIndex(
        new Index().on("extId", Sort.Direction.ASC).unique().named("extId"));

    // user: auth-provider sub lookup; email uniqueness
    var users = mongoTemplate.indexOps(User.class);
    users.createIndex(new Index().on("extId", Sort.Direction.ASC).unique().named("extId"));
    users.createIndex(new Index().on("email", Sort.Direction.ASC).unique().named("email"));

    // project: case-insensitive name uniqueness
    mongoTemplate.indexOps(Project.class).createIndex(
        new Index().on("name", Sort.Direction.ASC).unique()
            .collation(Collation.of("en").strength(2)).named("name_idx"));

    // agent: case-insensitive name unique per project; ticker's due scan (findDue)
    var agents = mongoTemplate.indexOps(Agent.class);
    agents.createIndex(new Index().on("projectId", Sort.Direction.ASC).on("name", Sort.Direction.ASC).unique()
        .collation(Collation.of("en").strength(2)).named("project_name_idx"));
    agents.createIndex(new Index().on("schedule.enabled", Sort.Direction.ASC)
        .on("schedule.nextFireAt", Sort.Direction.ASC).named("schedule_due"));

    // run: runs by agent, project, parent run; webhook Idempotency-Key unique per agent on runs that carry one
    var runs = mongoTemplate.indexOps(Run.class);
    runs.createIndex(new Index().on("agentId", Sort.Direction.ASC).named("agentId"));
    runs.createIndex(new Index().on("projectId", Sort.Direction.ASC).named("projectId"));
    runs.createIndex(new Index().on("origin.parents.0.runId", Sort.Direction.ASC).named("parent_run"));
    runs.createIndex(new Index().on("agentId", Sort.Direction.ASC).on("origin.idempotencyKey", Sort.Direction.ASC)
        .unique().partial(PartialIndexFilter.of(Criteria.where("origin.idempotencyKey").exists(true)))
        .named("idempotency_key"));

    // event: run timeline; project Results page (newest first by _id)
    var events = mongoTemplate.indexOps(Event.class);
    events.createIndex(new Index().on("runId", Sort.Direction.ASC).named("runId"));
    events.createIndex(new Index().on("projectId", Sort.Direction.ASC).on("eventType", Sort.Direction.ASC)
        .on("_id", Sort.Direction.DESC).named("project_type"));

    // form: project list; unique publicToken on forms with public link enabled
    var forms = mongoTemplate.indexOps(Form.class);
    forms.createIndex(new Index().on("projectId", Sort.Direction.ASC).named("project"));
    forms.createIndex(new Index().on("publicToken", Sort.Direction.ASC).unique()
        .partial(PartialIndexFilter.of(Criteria.where("publicToken").type(5))).named("public_token"));

    // table & tableRow: unique table name per project; unique row key per table
    mongoTemplate.indexOps(Table.class).createIndex(
        new Index().on("projectId", Sort.Direction.ASC).on("name", Sort.Direction.ASC).unique().named("project_name"));
    mongoTemplate.indexOps(TableRow.class).createIndex(
        new Index().on("tableId", Sort.Direction.ASC).on("key", Sort.Direction.ASC).unique().named("table_key"));

    // upload: plain expiresAt index backs the orphan sweep (no TTL index — sweep deletes the stored object first)
    mongoTemplate.indexOps(Upload.class).createIndex(
        new Index().on("expiresAt", Sort.Direction.ASC).named("expiresAt"));

    // mcpConnection: case-insensitive label uniqueness (tool-prefix slug)
    mongoTemplate.indexOps(McpConnection.class).createIndex(
        new Index().on("label", Sort.Direction.ASC).unique()
            .collation(Collation.of("en").strength(2)).named("label_idx"));

    // secret: name uniqueness
    mongoTemplate.indexOps(Secret.class).createIndex(
        new Index().on("name", Sort.Direction.ASC).unique().named("name_idx"));

    // agent transcripts (spring-ai-session): sessions by userId and one session's events in order
    mongoTemplate.indexOps(MongoSessionRepository.COLLECTION)
        .createIndex(new Index().on("userId", Sort.Direction.ASC).named("userId"));
    mongoTemplate.indexOps(MongoSessionRepository.EVENTS)
        .createIndex(new Index().on("sessionId", Sort.Direction.ASC).on("seq", Sort.Direction.ASC)
            .named("session_seq"));

    log.info("Created single-tenant indexes for all collections");
  }

  /// No-op — initial index creation is idempotent.
  @Rollback
  public void rollback() {
    log.info("Rollback for pu-001-initial is a no-op");
  }
}
