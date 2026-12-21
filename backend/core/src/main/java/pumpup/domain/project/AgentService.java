package pumpup.domain.project;

import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.core.PropertyPath;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pumpup.common.Records;
import pumpup.common.Utils;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.ProjectTypes.Schedule;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.data.Upload.Owner;
import pumpup.external.AppEvents;
import pumpup.external.AppEvents.AgentChanged;
import pumpup.external.AppEvents.AgentCreated;
import pumpup.external.AppEvents.ProjectDeleted;
import pumpup.external.AnalyticsService;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.data.mongodb.core.query.Update.update;
import static pumpup.common.Utils.mkPath;

/// Data-ops for the agent definition aggregate: resolve/create/edit agents, replace the step
/// graph without stranding live runs, and delete. Run writes and event appends live in
/// [RunService].
@Service
@RequiredArgsConstructor
public class AgentService {

  private final AgentRepository agentRepository;
  private final MongoTemplate mongoTemplate;
  private final ProjectRepository projectRepository;
  private final UploadClaimService uploadClaimService;
  private final ContextService contextService;
  private final ApplicationEventPublisher publisher;
  private final RunService runService;
  private final Clock clock;
  private final AnalyticsService analytics;

  /// Create an agent in the project at version 1 with the given definition and its files claimed; a case-variant
  /// of a name in that project is a conflict (the collated unique index refuses the insert).
  @Transactional
  public Agent createAgent(ObjectId projectId, String name, String instructions, Steps steps, Document metadata,
      List<Attachment> files) {
    var project = projectRepository.findByIdThrow(projectId);
    ContextService.mkEnv(metadata); // refuses a bad env entry
    // a name given twice keeps the last file; the displaced upload was never claimed, so the sweep takes it
    var attachedFiles = Types.Attachment.mkUnion(List.of(), files).first();
    var agent = Agent.create(project.id(), name.trim())
        .withInstructions(instructions)
        .withSteps(steps)
        .withMetadata(metadata)
        .withFiles(attachedFiles);
    var inserted = agentRepository.insert(agent);
    // the claim stamps the agent id, which only the insert assigns
    var owner = new Owner.Agent(inserted.id());
    inserted.files().forEach(file -> uploadClaimService.claim(file.uploadId(), owner));
    publisher.publishEvent(new AgentCreated(inserted));
    capture("project:agent_create", inserted);
    return inserted;
  }

  /// Edit the name, instructions and files in one write — null or empty leaves a part unchanged; the
  /// revision moves. Renaming onto the name of another agent in the project conflicts (the unique index refuses
  /// the save).
  @Transactional
  public Agent updateAgent(ObjectId id, @Nullable String name, @Nullable String instructions,
      List<Attachment> addFiles, List<String> removeFiles) {
    var updated = agentRepository.updateById(id, agent -> {
      var owner = new Owner.Agent(agent.id());
      var remainingFiles = contextService.doFileChanges(agent.files(), addFiles, removeFiles, owner);
      return Records.update(agent)
          .with(name, (agent1, name1) -> agent1.withName(name1.trim()))
          .with(instructions, Agent::withInstructions)
          .build()
          .withFiles(remainingFiles)
          .bumpVersion();
    });
    publishChanged(updated);
    capture("project:agent_update", updated);
    return updated;
  }

  /// Tell live tabs the agent moved — every write but create publishes this.
  private void publishChanged(Agent agent) {
    publisher.publishEvent(new AgentChanged(agent.id()));
  }

  /// An analytics `project:` event on the agent, under the request user.
  private void capture(String event, Agent agent) {
    analytics.capture(event, Map.of("project_id", agent.projectId().toString(), "agent_id", agent.id().toString(),
        "agent", agent.name()));
  }

  /// An analytics `project:` event on the agent with one extra property.
  private void capture(String event, Agent agent, String key, Object value) {
    analytics.capture(event, Map.of("project_id", agent.projectId().toString(), "agent_id", agent.id().toString(),
        "agent", agent.name(), key, value));
  }

  /// Apply an atomic metadata patch (set / setOnce / unset over top-level keys) to the agent's
  /// bag — agent context, so the revision moves.
  public Agent updateMetadata(ObjectId id, MetadataPatch patch) {
    var updated = agentRepository.updateById(id, agent -> {
      var metadata = ContextService.patchMetadata(agent.metadata(), patch);
      return agent.withMetadata(metadata).bumpVersion();
    });
    publishChanged(updated);
    capture("project:metadata_update", updated);
    return updated;
  }

  /// Attach uploaded files as agent context: each distinct upload is claimed atomically with the list
  /// write, so a bad id rejects the whole batch; a same-label file replaces, releasing the displaced upload.
  @Transactional
  public Agent attachFiles(ObjectId id, List<Attachment> files) {
    var updated = agentRepository.updateById(id, agent -> {
      var owner = new Owner.Agent(agent.id());
      var merged = contextService.doFileChanges(agent.files(), files, List.of(), owner);
      return agent.withFiles(merged).bumpVersion();
    });
    publishChanged(updated);
    capture("project:file_add", updated);
    return updated;
  }

  /// Detach one context file — the upload's claim releases (the hourly sweep then deletes it) and it
  /// drops off the list.
  @Transactional
  public Agent detachFile(ObjectId id, ObjectId uploadId) {
    var updated = agentRepository.updateById(id, agent -> {
      var remaining = contextService.detach(agent.files(), uploadId);
      return agent.withFiles(remaining).bumpVersion();
    });
    publishChanged(updated);
    capture("project:file_remove", updated);
    return updated;
  }

  /// Replace the whole step graph — refused (409) if a live run would be stranded without a `remap` target;
  /// each affected run then moves via [RunService#remapStrandedRuns]. Structural validity is [Steps#isGraphValid]'s.
  @Transactional
  public Agent updateSteps(ObjectId id, Steps steps, Map<String, String> remap) {
    var updated = agentRepository.updateById(id, agent -> {
      runService.remapStrandedRuns(agent, steps, remap);
      return agent.withSteps(steps).bumpVersion();
    });
    publishChanged(updated);
    capture("project:steps_update", updated);
    return updated;
  }

  /// Fire a due schedule slot: the run insert and the `nextFireAt` advance commit together, so a slot
  /// fires exactly once — a crash rolls both back and the next tick retries. Missed slots collapse into one.
  @Transactional
  public Run fireSchedule(Agent agent, Instant now) {
    var schedule = agent.schedule();
    if (!(schedule instanceof Schedule(_, var zone, _, var data, var text, Instant slot) && slot != null))
      throw new IllegalStateException("Agent %s has no due slot".formatted(agent.id()));
    var name = RunService.mkTimedName(agent.name(), slot, ZoneId.of(zone));
    var input = new RunData(data, List.of(), text);
    var run = runService.createRun(agent, name, input, new Origin.ScheduleOrigin());
    advanceSchedule(agent, schedule, now);
    return run;
  }

  /// Consume a due slot without a run — the caller refused it (billing); the schedule keeps its cadence.
  public void skipSchedule(Agent agent, Instant now) {
    var schedule = Objects.requireNonNull(agent.schedule(), "Agent %s has no schedule".formatted(agent.id()));
    advanceSchedule(agent, schedule, now);
  }

  /// Advance `nextFireAt` past the due slot — a targeted $set keyed on the slot, not save(): a concurrent edit
  /// or removal of the schedule wins. An agent write, so the tenant's live tabs hear of it.
  private void advanceSchedule(Agent agent, Schedule schedule, Instant now) {
    var nextFireAt = PropertyPath.of(Agent::schedule).then(Schedule::nextFireAt);
    mongoTemplate.updateFirst(
        query(where(Agent::id).is(agent.id()).and(nextFireAt).is(schedule.nextFireAt())),
        update(nextFireAt, schedule.next(now)), Agent.class);
    publishChanged(agent);
  }

  /// Set, or with null remove, the agent's schedule. `nextFireAt` is derived here — the first slot
  /// after now while enabled, none when disabled. Not agent context, so the revision doesn't move.
  public Agent updateSchedule(ObjectId id, @Nullable Schedule schedule) {
    var synced = Utils.mapIfNonNull(schedule,
        s -> s.withNextFireAt(s.enabled() ? s.next(clock.instant()) : null));
    var updated = agentRepository.updateById(id, agent -> agent.withSchedule(synced));
    publishChanged(updated);
    capture("project:schedule_update", updated, "has_schedule", schedule != null);
    return updated;
  }

  /// Set how a call to the agent's webhook URL authenticates; the URL and on/off stay.
  public Agent setWebhookAuth(ObjectId id, WebhookAuth auth) {
    var updated = agentRepository.updateById(id, agent -> agent.withWebhookAuth(auth));
    publishChanged(updated);
    return updated;
  }

  /// Turn the agent's webhook on with a new URL token, or off; the old URL stops working either way. The mode stays.
  public Agent setWebhookEnabled(ObjectId id, boolean on) {
    var token = on ? UUID.randomUUID() : null;
    var updated = agentRepository.updateById(id, agent -> agent.withWebhookToken(token));
    publishChanged(updated);
    return updated;
  }

  /// Remove `names` from the agent's MCP tool list, keeping the order of the rest. Not agent context, so the revision
  /// doesn't move.
  public void removeMcpTools(ObjectId id, Set<String> names) {
    // a targeted $pullAll, not load and save: a run may add to the list meanwhile
    var update = new Update().pullAll(mkPath(Agent::mcpTools), names.toArray());
    mongoTemplate.updateFirst(query(where(Agent::id).is(id)), update, Agent.class);
  }

  /// Append the `names` the agent's MCP tool list lacks, sorted, keeping a concurrent [#removeMcpTools]; no write
  /// when it lacks none.
  public void addNewMcpTools(Agent agent, Collection<String> names) {
    var newTools = new TreeSet<>(names);
    newTools.removeAll(agent.mcpTools());
    // a targeted $addToSet, not load and save: a run writes this while assistant may edit the list
    if (!newTools.isEmpty()) {
      var update = new Update().addToSet(mkPath(Agent::mcpTools)).each(newTools.toArray());
      mongoTemplate.updateFirst(query(where(Agent::id).is(agent.id())), update, Agent.class);
    }
  }

  /// Hard-delete an agent, cascading its events, runs and forms atomically. Every upload the agent or its runs
  /// held releases, so the hourly sweep reclaims the blobs the cascade orphans.
  @Transactional
  public void deleteAgent(ObjectId id) {
    var agent = agentRepository.findByIdThrow(id);
    agent.files().stream().map(Types.Attachment::uploadId).distinct().forEach(uploadClaimService::release);
    agentRepository.delete(agent);
    // its runs and forms go in this transaction
    publisher.publishEvent(new AppEvents.AgentDeleted(agent));
    publishChanged(agent);
    capture("project:agent_delete", agent);
  }

  /// Delete every agent of the deleted project, with all that [#deleteAgent] cascades, in the
  /// project-delete transaction.
  @EventListener
  public void onProjectDeleted(ProjectDeleted e) {
    agentRepository.findByProjectId(e.project().id()).forEach(agent -> deleteAgent(agent.id()));
  }
}
