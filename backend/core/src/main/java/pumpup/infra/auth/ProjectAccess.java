package pumpup.infra.auth;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.domain.project.Project;
import pumpup.domain.run.Event;
import pumpup.domain.project.Agent;
import pumpup.domain.data.Form;
import pumpup.domain.run.Run;

import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/// Project membership checks for the calling user, called as the first line of the RPC procedures and assistant tools
/// that name a project, an agent, a run, a request event or a form.
@Service
@RequiredArgsConstructor
public class ProjectAccess {

  private final MongoTemplate mongoTemplate;

  /// What an id names, for a check that starts from something inside a project.
  public enum ProjectOf {
    AGENT(Agent.class),
    RUN(Run.class),
    EVENT(Event.class),
    FORM(Form.class);

    private final Class<?> entity;

    ProjectOf(Class<?> entity) {
      this.entity = entity;
    }
  }

  /// Refuses (403) unless the caller is a member of the project.
  public void requireMember(ObjectId projectId) {
    if (!isMember(projectId))
      throw new AccessDeniedException("Only a member of this project can do this");
  }

  /// Whether the caller is a member of the project; false for an unknown project.
  public boolean isMember(ObjectId projectId) {
    var caller = AuthUtils.getPrincipal();
    var isMember = query(where(Project::id).is(projectId))
        .addCriteria(where(Project::members).is(caller.userId()));
    return mongoTemplate.exists(isMember, Project.class);
  }

  /// [#requireMember(ObjectId)] for the project that `id` is in; an unknown id is a 404.
  public void requireMember(ProjectOf of, ObjectId id) {
    var projectId = findProjectId(of, id);
    requireMember(projectId);
  }

  /// Refuses (403) unless the caller is an owner of the project.
  public void requireOwner(ObjectId projectId) {
    if (!isOwner(projectId))
      throw new AccessDeniedException("Only an owner of this project can do this");
  }

  /// Whether the caller is an owner of the project; false for an unknown project.
  public boolean isOwner(ObjectId projectId) {
    var caller = AuthUtils.getPrincipal();
    var isOwner = query(where(Project::id).is(projectId))
        .addCriteria(where(Project::owners).is(caller.userId()));
    return mongoTemplate.exists(isOwner, Project.class);
  }

  /// [#requireOwner(ObjectId)] for the project that `id` is in; an unknown id is a 404.
  public void requireOwner(ProjectOf of, ObjectId id) {
    var projectId = findProjectId(of, id);
    requireOwner(projectId);
  }

  /// The project that `id` is in, read as that one field; a 404 when `id` names nothing.
  private ObjectId findProjectId(ProjectOf of, ObjectId id) {
    // `_id` by name: the entity type varies, and every document has it
    var byId = query(where("_id").is(id));
    return mongoTemplate.query(of.entity).as(ProjectRef.class).matching(byId).first().map(ProjectRef::projectId)
        .orElseThrow(ResourceNotFoundException::new);
  }

  /// Projection of an agent, run, event or form to its project.
  private record ProjectRef(ObjectId projectId) {
  }

  /// The ids of the projects the caller is a member of, read as the ids alone.
  public Set<ObjectId> findMemberProjectIds() {
    var userId = AuthUtils.getPrincipal().userId();
    var byMember = query(where(Project::members).is(userId));
    var projectIds = mongoTemplate.findDistinct(byMember, "_id", Project.class, ObjectId.class);
    return Set.copyOf(projectIds);
  }
}
