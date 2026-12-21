package pumpup.domain.project;

import com.google.common.collect.Sets;
import module java.base;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.MongoExpression;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import pumpup.common.Records;
import pumpup.common.exceptions.Exceptions.ConflictException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.AuthService;
import pumpup.domain.auth.User;
import pumpup.domain.common.Types;
import pumpup.domain.data.TableService;
import pumpup.domain.common.AtomicPatch;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.data.FormService;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.Upload.Owner.Assistant;
import pumpup.domain.integration.IntegrationService;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.data.Upload.Owner;
import pumpup.external.AppEvents;
import pumpup.external.AppEvents.ProjectChanged;
import pumpup.external.AppEvents.ProjectCreated;
import pumpup.external.AppEvents.ProjectDeleted;
import pumpup.external.AnalyticsService;
import pumpup.infra.auth.AuthUtils;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static pumpup.common.Utils.mkPath;

/// Data-ops for the project aggregate: create, edit its shared context and connection bindings, and delete.
/// Agent writes live in [AgentService], form writes in [FormService], table writes in [TableService].
@Service
@RequiredArgsConstructor
public class ProjectService {

  private final ProjectRepository projectRepository;
  private final AuthService authService;
  private final IntegrationService integrationService;
  private final UploadClaimService uploadClaimService;
  private final ContextService contextService;
  private final MongoTemplate mongoTemplate;
  private final ApplicationEventPublisher publisher;
  private final AnalyticsService analytics;

  /// The projects the caller is a member of.
  public List<Project> findProjects() {
    var userId = AuthUtils.getPrincipal().userId();
    return projectRepository.findByMembers(userId);
  }

  /// The users who are members of the project.
  public List<User> findMembers(ObjectId projectId) {
    var project = projectRepository.findByIdThrow(projectId);
    return authService.findUsers(project.members());
  }

  /// Create a project with no agents, its shared context set and its files claimed; a case-variant of an
  /// existing name is a conflict (the collated unique index refuses the insert).
  @Transactional
  public Project createProject(String name, String icon, String instructions, Document metadata,
      List<Attachment> files) {
    ContextService.mkEnv(metadata); // refuses a bad env entry
    // a name given twice keeps the last file; the displaced upload was never claimed, so the sweep takes it
    var attachedFiles = Types.Attachment.mkUnion(List.of(), files).first();
    var principal = AuthUtils.getPrincipal();
    var project = Project.create(name.trim(), icon, principal.userId())
        .withInstructions(instructions)
        .withMetadata(metadata)
        .withFiles(attachedFiles);
    var inserted = projectRepository.insert(project);
    // the claim stamps the project id, which only the insert assigns
    var owner = new Owner.Project(inserted.id());
    inserted.files().forEach(file -> uploadClaimService.claim(file.uploadId(), owner));
    publisher.publishEvent(new ProjectCreated(inserted));
    publishChanged(inserted);
    capture("project:project_create", inserted);
    return inserted;
  }

  /// Edit the display name, icon, shared instructions and files in one write — null or empty leaves a part
  /// unchanged. Renaming onto another project's name conflicts (the unique index refuses the save).
  @Transactional
  public Project updateProject(ObjectId id, @Nullable String name, @Nullable String icon,
      @Nullable String instructions,
      List<Attachment> addFiles, List<String> removeFiles) {
    var updated = projectRepository.updateById(id, project -> {
      var owner = new Owner.Project(project.id());
      var remainingFiles = contextService.doFileChanges(project.files(), addFiles, removeFiles, owner);
      return Records.update(project)
          .with(name, (app1, name1) -> app1.withName(name1.trim()))
          .with(icon, Project::withIcon)
          .with(instructions, Project::withInstructions)
          .build()
          .withFiles(remainingFiles)
          .bumpVersion();
    });
    publishChanged(updated);
    capture("project:project_update", updated);
    return updated;
  }

  /// Apply an atomic metadata patch (set / setOnce / unset over top-level keys) to the project's shared bag.
  public Project updateMetadata(ObjectId id, MetadataPatch patch) {
    var updated = projectRepository.updateById(id, project -> {
      var metadata = ContextService.patchMetadata(project.metadata(), patch);
      return project.withMetadata(metadata).bumpVersion();
    });
    publishChanged(updated);
    capture("project:metadata_update", updated);
    return updated;
  }

  /// The pad after a write.
  ///
  /// @param applied false when a setOnce key was held, and nothing changed.
  /// @param scratchPad The whole pad.
  public record ScratchPadResult(boolean applied, Document scratchPad) {
  }

  /// Apply an atomic patch to the project's scratch pad, all or nothing; refused when it could pass the size cap,
  /// unless it only unsets keys. Does not move `version`.
  public ScratchPadResult patchScratchPad(ObjectId id, AtomicPatch patch) {
    if (patch.isEmpty())
      throw new ValidationException("nothing to change: pass at least one operation");
    var root = mkPath(Project::scratchPad);
    // no version bump: the pad rides the turn message, not the cached context
    // one conditional update: setOnce keys free and room for the growth, else no match
    var query = query(where(Project::id).is(id));
    // unset-only skips the cap: it must clear a pad already over it
    if (!patch.isUnsetOnly()) {
      var room = Project.SCRATCH_PAD_MAX_BYTES - patch.calcGrowthBytes();
      MongoExpression fits = () -> new Document("$lte",
          List.of(new Document("$bsonSize", "$%s".formatted(root)), room));
      query.addCriteria(Criteria.expr(fits));
    }
    patch.mkFreeCriteria(root).forEach(query::addCriteria);
    var update = patch.mkUpdate(root);
    var returnNew = FindAndModifyOptions.options().returnNew(true);
    var updated = mongoTemplate.findAndModify(query, update, returnNew, Project.class);
    return switch (updated) {
      case null -> findRefusal(id, patch);
      case Project project -> {
        publishChanged(project);
        yield new ScratchPadResult(true, project.scratchPad());
      }
    };
  }

  /// Why a scratch pad patch matched nothing: a held setOnce key gives the pad back unchanged, no room throws.
  private ScratchPadResult findRefusal(ObjectId id, AtomicPatch patch) {
    var project = projectRepository.findByIdThrow(id); // a bad id 404s
    var held = patch.findHeld(project.scratchPad());
    if (held.isEmpty()) {
      var size = AtomicPatch.calcBsonSize(project.scratchPad());
      throw new ValidationException("scratch pad full: %d of %d bytes; unset keys first".formatted(size,
          Project.SCRATCH_PAD_MAX_BYTES));
    }
    return new ScratchPadResult(false, project.scratchPad());
  }

  /// Attach uploaded files as shared agent context: each distinct upload is claimed atomically with the list
  /// write, so a bad id rejects the whole batch; a same-label file replaces, releasing the displaced upload.
  @Transactional
  public Project attachFiles(ObjectId id, List<Attachment> files) {
    var updated = projectRepository.updateById(id, project -> {
      var owner = new Owner.Project(project.id());
      var merged = contextService.doFileChanges(project.files(), files, List.of(), owner);
      return project.withFiles(merged).bumpVersion();
    });
    publishChanged(updated);
    capture("project:file_add", updated);
    return updated;
  }

  /// Detach one shared context file — the upload's claim releases (the hourly sweep then deletes it) and it
  /// drops off the list.
  @Transactional
  public Project detachFile(ObjectId id, ObjectId uploadId) {
    var updated = projectRepository.updateById(id, project -> {
      var remaining = contextService.detach(project.files(), uploadId);
      return project.withFiles(remaining).bumpVersion();
    });
    publishChanged(updated);
    capture("project:file_remove", updated);
    return updated;
  }

  /// Claim the uploads of an assistant message's attachments, all or none: a bad id rejects the whole message.
  @Transactional
  public void claimChatFiles(ObjectId id, List<ObjectId> uploadIds) {
    var owner = new Assistant(id);
    uploadIds.forEach(uploadId -> uploadClaimService.claim(uploadId, owner));
  }

  /// Change the bound connections with `change`, whose MCP tools the hosted agent gets in each of the
  /// project's agents.
  public Project updateMcpConnections(ObjectId id, UnaryOperator<Set<ObjectId>> change) {
    var updated = projectRepository.updateById(id, project -> {
      var connections = change.apply(project.mcpConnections());
      // tenant-scoped read: another tenant's id is as unknown as a made-up one
      if (integrationService.findConnections(connections).size() != connections.size()) {
        throw new ValidationException("Unknown MCP connection");
      }
      return project.withMcpConnections(connections).bumpVersion();
    });
    publishChanged(updated);
    analytics.capture("project:mcp_connections_update",
        Map.of("project_id", updated.id().toString(), "project", updated.name(), "count",
            updated.mcpConnections().size()));
    return updated;
  }

  /// Replace the members with those of `members` who are users of this org; an owner left out stops being an owner,
  /// refused when no owner is left.
  public Project updateMembers(ObjectId id, Set<ObjectId> members) {
    var orgUserIds = authService.findOrgUserIds();
    var kept = Sets.intersection(members, orgUserIds);
    var updated = projectRepository.updateById(id, project -> {
      // owners were checked as org users when they became owners
      var owners = Sets.intersection(project.owners(), members).immutableCopy();
      if (owners.isEmpty())
        throw new ValidationException("A project needs at least one owner");
      return project.withOwners(owners).withMembers(mkMembers(kept, owners));
    });
    publishChanged(updated);
    capture("project:project_update_members", updated);
    return updated;
  }

  /// Change the owners with `change`, each made a member; refused when empty or when one is not a user of this org.
  public Project updateOwners(ObjectId id, UnaryOperator<Set<ObjectId>> change) {
    var orgUserIds = authService.findOrgUserIds();
    var updated = projectRepository.updateById(id, project -> {
      var owners = change.apply(project.owners());
      if (owners.isEmpty())
        throw new ValidationException("A project needs at least one owner");
      if (!orgUserIds.containsAll(owners))
        throw new ValidationException("An owner is not a user of this organization");
      return project.withOwners(owners).withMembers(mkMembers(project.members(), owners));
    });
    publishChanged(updated);
    capture("project:project_update_owners", updated);
    return updated;
  }

  /// `members` with the owners added.
  private static Set<ObjectId> mkMembers(Set<ObjectId> members, Set<ObjectId> owners) {
    return Sets.union(members, owners).immutableCopy();
  }

  /// Hard-delete a project with its agents, their runs and their events, its chat and its template, atomically; the
  /// project's own file uploads release, so the hourly sweep reclaims them.
  @Transactional
  public void deleteProject(ObjectId id) {
    var project = projectRepository.findByIdThrow(id);
    project.files().stream().map(Types.Attachment::uploadId).forEach(uploadClaimService::release);
    projectRepository.delete(project);
    // its agents, tables, template and chat session go in this transaction
    publisher.publishEvent(new ProjectDeleted(project));
    publishChanged(project);
    capture("project:project_delete", project);
  }

  /// Take the deleted user off the owners and members of every project; a project they solely owned is left
  /// with none.
  @EventListener
  public void onUserDeleted(AppEvents.UserDeleted e) {
    var userId = e.user().id();
    // owners are within members, so this finds every project they own too
    var projects = projectRepository.findByMembers(userId);
    for (var project : projects) {
      var updated = projectRepository.updateById(project.id(), a -> a.withOwners(mkWithout(a.owners(), userId))
          .withMembers(mkWithout(a.members(), userId)));
      publishChanged(updated);
    }
  }

  /// `ids` without `id`.
  private static Set<ObjectId> mkWithout(Set<ObjectId> ids, ObjectId id) {
    return ids.stream().filter(i -> !i.equals(id)).collect(Collectors.toSet());
  }

  /// Conflict while a project uses the connection — the guard before the connection is removed.
  public void requireConnectionUnused(ObjectId connectionId) {
    var bound = projectRepository.findByMcpConnections(connectionId).stream().map(Project::name)
        .collect(Collectors.joining(", "));
    if (!bound.isEmpty()) {
      throw new ConflictException("Still used by: %s. Remove it from those projects first.".formatted(bound));
    }
  }

  /// Tell live tabs the project moved — every write publishes this.
  private void publishChanged(Project project) {
    publisher.publishEvent(new ProjectChanged(project.id()));
  }

  /// An analytics `project:` event on the project, under the request user.
  private void capture(String event, Project project) {
    analytics.capture(event, Map.of("project_id", project.id().toString(), "project", project.name()));
  }
}
