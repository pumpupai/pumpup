package pumpup.io.rpc.hitl;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import com.google.common.collect.Sets;
import org.bson.Document;

import pumpup.core.upload.UploadService;
import pumpup.core.upload.UploadService.ResolvedUpload;
import pumpup.common.auth.Role;
import pumpup.domain.auth.User;
import pumpup.domain.auth.UserRepository;
import pumpup.domain.data.TableRepository;
import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowPage;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.project.ProjectService;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.ProjectTypes.AgentSummary;
import pumpup.domain.data.FormRepository;
import pumpup.domain.data.FormService;
import pumpup.domain.run.Event;
import pumpup.domain.run.Event.Payload.ResultsPublished;
import pumpup.domain.run.HitlSearchService;
import pumpup.domain.run.Run;
import pumpup.domain.run.RunRepository;
import pumpup.external.NotificationService;
import pumpup.infra.auth.ProjectAccess;
import pumpup.infra.auth.ProjectAccess.ProjectOf;
import pumpup.infra.auth.AuthUtils;
import pumpup.infra.auth.RequiresRole;
import pumpup.io.rpc.dto.ProjectDto.ProjectAdminListResult;
import pumpup.io.rpc.dto.ProjectDto.ProjectAdminRow;
import pumpup.io.rpc.dto.ProjectDto.ProjectAttachFilesInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectConnectionInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectCreateInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectDetachFileInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectDetail;
import pumpup.io.rpc.dto.ProjectDto.ProjectListResult;
import pumpup.io.rpc.dto.ProjectDto.ProjectMembersInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectOwnersInput;
import pumpup.io.rpc.dto.ProjectDto.ProjectRow;
import pumpup.io.rpc.dto.ProjectDto.ProjectUpdateInput;
import pumpup.io.rpc.dto.ProjectDto.FormPublicInput;
import pumpup.io.rpc.dto.ProjectDto.FormRow;
import pumpup.io.rpc.dto.ProjectDto.ResultRow;
import pumpup.io.rpc.dto.ProjectDto.ResultsInput;
import pumpup.io.rpc.dto.ProjectDto.ResultsPage;
import pumpup.io.rpc.dto.ProjectDto.TableRowsInput;
import pumpup.io.rpc.dto.ProjectDto.UserListResult;
import pumpup.io.rpc.dto.CommonDto.IdWrapper;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.RpcDtoMapper;
import pumpup.io.rpc.dto.SystemDto.NotificationTokenResp;
import com.pumpup.jrpc.api.*;

/// `projects.*` procedures — project discovery, create, edit, files, members, form links, table rows, results and
/// delete for the SPA.
/// Every project row carries its agents.
@Service
@RpcEndpoint(prefix = "projects", surface = "spa")
@RequiredArgsConstructor
public class ProjectsEndpoint implements RpcBean {

  static final int DEFAULT_TABLE_PAGE_SIZE = 50;
  static final int RESULTS_PAGE_SIZE = 20;

  private final ProjectRepository projectRepository;
  private final ProjectService projectService;
  private final ProjectAccess projectAccess;
  private final AgentRepository agentRepository;
  private final FormRepository formRepository;
  private final FormService formService;
  private final TableRepository tableRepository;
  private final TableService tableService;
  private final HitlSearchService hitlSearchService;
  private final RunRepository runRepository;
  private final UploadService uploadService;
  private final UserRepository userRepository;
  private final NotificationService notificationService;
  private final RpcDtoMapper mapper;

  /// `projects.list` — the projects the caller sees, each with its agents. Query, no gate.
  @Query
  public ProjectListResult list(Unit in) {
    var agentsByProject = agentRepository.findSummariesBy().stream()
        .collect(Collectors.groupingBy(AgentSummary::projectId));
    var items = projectService.findProjects().stream()
        .map(project -> {
          var agents = agentsByProject.getOrDefault(project.id(), List.of());
          return mapper.toProjectRow(project, agents);
        })
        .toList();
    return new ProjectListResult(items);
  }

  /// `projects.get` — one project in full, with its agents. Query, member-gated.
  @Query
  public ProjectDetail get(IdWrapper in) {
    projectAccess.requireMember(in.id());
    var project = projectRepository.findByIdThrow(in.id());
    return loadProjectDetail(project);
  }

  /// The project's full view, with its agents, forms and tables read fresh.
  private ProjectDetail loadProjectDetail(Project project) {
    var agents = agentRepository.findSummariesByProjectId(project.id());
    var forms = formRepository.findByProjectIdOrderByIdAsc(project.id());
    var tables = tableRepository.findByProjectIdOrderByIdAsc(project.id());
    return mapper.toProjectDetail(project, agents, forms, tables);
  }

  /// `projects.create` — a new project with no agents, owned by the caller. Mutation, no gate.
  @Mutation
  public ProjectRow create(ProjectCreateInput in) {
    var project = projectService.createProject(in.name(), Project.DEFAULT_ICON, "", new Document(), List.of());
    return mapper.toProjectRow(project, List.of());
  }

  /// `projects.update` — rename and/or change the icon; the assistant changes everything else.
  /// Mutation, owner-gated.
  @Mutation
  public ProjectDetail update(ProjectUpdateInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.updateProject(in.id(), in.name(), in.icon(), null, List.of(), List.of());
    return loadProjectDetail(project);
  }

  /// `projects.attachFiles` — claim uploads as project context files. Mutation, owner-gated.
  @Mutation
  public ProjectDetail attachFiles(ProjectAttachFilesInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.attachFiles(in.id(), in.files());
    return loadProjectDetail(project);
  }

  /// `projects.detachFile` — drop one context file; it re-orphans and the sweep deletes it.
  /// Mutation, owner-gated.
  @Mutation
  public ProjectDetail detachFile(ProjectDetachFileInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.detachFile(in.id(), in.uploadId());
    return loadProjectDetail(project);
  }

  /// `projects.addConnection` — bind one connection to the project. Mutation, owner-gated.
  @Mutation
  public ProjectDetail addConnection(ProjectConnectionInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.updateMcpConnections(in.id(),
        current -> Sets.union(current, Set.of(in.connectionId())));
    return loadProjectDetail(project);
  }

  /// `projects.removeConnection` — unbind one connection from the project. Mutation, owner-gated.
  @Mutation
  public ProjectDetail removeConnection(ProjectConnectionInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.updateMcpConnections(in.id(),
        current -> Sets.difference(current, Set.of(in.connectionId())));
    return loadProjectDetail(project);
  }

  /// `projects.listMembers` — the project's members. Query, member-gated.
  @Query
  public UserListResult listMembers(IdWrapper in) {
    projectAccess.requireMember(in.id());
    var members = projectService.findMembers(in.id());
    return mkUserList(members);
  }

  /// `projects.listCandidates` — the org's active users, for the member picker. Query, owner-gated.
  @Query
  public UserListResult listCandidates(IdWrapper in) {
    projectAccess.requireOwner(in.id());
    var users = userRepository.findAll().stream().filter(User::isActive).toList();
    return mkUserList(users);
  }

  /// Users → the list result of the two user queries.
  private UserListResult mkUserList(List<User> users) {
    var items = users.stream().map(mapper::toUserRow).toList();
    return new UserListResult(items);
  }

  /// `projects.updateMembers` — replace the members; an owner left out stops being an owner. Mutation, owner-gated.
  @Mutation
  public ProjectDetail updateMembers(ProjectMembersInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.updateMembers(in.id(), in.members());
    return loadProjectDetail(project);
  }

  /// `projects.updateOwners` — replace the owners, each made a member. Mutation, owner-gated.
  @Mutation
  public ProjectDetail updateOwners(ProjectOwnersInput in) {
    projectAccess.requireOwner(in.id());
    var project = projectService.updateOwners(in.id(), _ -> in.owners());
    return loadProjectDetail(project);
  }

  /// `projects.setFormPublic` — turn a form's public link on with a new token, or off. Mutation, owner-gated.
  @Mutation
  public FormRow setFormPublic(FormPublicInput in) {
    projectAccess.requireOwner(ProjectOf.FORM, in.formId());
    var form = formService.setPublic(in.formId(), in.publicLink());
    return mapper.toFormRow(form);
  }

  /// `projects.tableRows` — one page of a table's rows, newest first, with the total for the pager.
  /// Query, member-gated.
  @Query
  public RowPage tableRows(TableRowsInput in) {
    var table = tableRepository.findByIdThrow(in.tableId());
    projectAccess.requireMember(table.projectId());
    var page = Objects.requireNonNullElse(in.page(), 0);
    var pageSize = Objects.requireNonNullElse(in.pageSize(), DEFAULT_TABLE_PAGE_SIZE);
    return tableService.pageRows(table, page, pageSize);
  }

  /// `projects.results` — one page of the files the project's agents published, newest publish first, optionally by
  /// agent and `[from, to)`. Query, member-gated (by `searchEvents`).
  @Query
  public ResultsPage results(ResultsInput in) {
    var events = hitlSearchService.searchEvents(in.projectId(), in.agentId(), null,
        List.of(Event.EventType.RESULTS_PUBLISHED), null, in.from(), in.to(), in.page(), RESULTS_PAGE_SIZE);
    // one batch per lookup: the uploads, the runs' names and the agents' names
    var uploadIds = events.items().stream()
        .flatMap(e -> findPublishedFiles(e).stream())
        .map(Attachment::uploadId)
        .toList();
    var uploads = uploadService.resolveAll(uploadIds);
    var runIds = events.items().stream().map(Event::runId).collect(Collectors.toSet());
    var runNames = runRepository.findAllById(runIds).stream().collect(Collectors.toMap(Run::id, Run::name));
    var agentNames = agentRepository.findSummariesByProjectId(in.projectId()).stream()
        .collect(Collectors.toMap(AgentSummary::id, AgentSummary::name));
    // a row per file, in event order; a file whose upload is gone (replaced or removed on the run) is left out
    var items = events.items().stream()
        .<ResultRow> mapMulti((e, out) -> {
          for (var f : findPublishedFiles(e))
            if (uploads.get(f.uploadId()) instanceof ResolvedUpload file)
              out.accept(mapper.toResultRow(e, f, file, agentNames.get(e.agentId()), runNames.get(e.runId())));
        })
        .toList();
    return new ResultsPage(items, events.total());
  }

  /// The files of a `results_published` event; none for any other type.
  private static List<Attachment> findPublishedFiles(Event event) {
    return event.payload() instanceof ResultsPublished(var files) ? files : List.of();
  }

  /// `projects.listAll` — every project in the org with its owners' names, for the takeover list. Query, admin only.
  @Query
  @RequiresRole(Role.ADMIN)
  public ProjectAdminListResult listAll(Unit in) {
    var projects = projectRepository.findAll();
    var ownerIds = projects.stream().flatMap(project -> project.owners().stream()).collect(Collectors.toSet());
    var ownerNames = userRepository.findAllById(ownerIds).stream()
        .collect(Collectors.toMap(User::id, User::fullName));
    var items = projects.stream()
        .map(project -> {
          var names = project.owners().stream().map(ownerNames::get).sorted().toList();
          return new ProjectAdminRow(project.id(), project.name(), project.icon(), project.owners(), names);
        })
        .toList();
    return new ProjectAdminListResult(items);
  }

  /// `projects.takeOver` — add the caller to the project's owners. Mutation, admin only.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public ProjectDetail takeOver(IdWrapper in) {
    var callerId = AuthUtils.getPrincipal().userId();
    var project = projectService.updateOwners(in.id(),
        owners -> Stream.concat(owners.stream(), Stream.of(callerId)).collect(Collectors.toSet()));
    return loadProjectDetail(project);
  }

  /// `projects.delete` — hard delete, cascading the project's agents, their runs and their events.
  /// Mutation, owner-gated.
  @Mutation
  public IdWrapper delete(IdWrapper in) {
    projectAccess.requireOwner(in.id());
    projectService.deleteProject(in.id());
    return in;
  }

  /// `projects.slackToken` — a notification token to pick the project's Slack channels. Query, owner-gated.
  @Query
  public NotificationTokenResp slackToken(IdWrapper in) {
    projectAccess.requireOwner(in.id());
    var principal = AuthUtils.getPrincipal();
    var token = notificationService.issueProjectSlackToken(principal.userId(), principal.tenantId(), in.id());
    return new NotificationTokenResp(principal.userId(), token);
  }
}
