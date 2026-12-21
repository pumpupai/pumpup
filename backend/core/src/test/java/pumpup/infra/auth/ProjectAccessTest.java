package pumpup.infra.auth;

import module java.base;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;

import org.springframework.security.access.AccessDeniedException;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.auth.Role;
import pumpup.domain.auth.User;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectService;
import pumpup.domain.run.Event;
import pumpup.domain.run.EventRepository;
import pumpup.domain.run.HitlSearchService;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.run.RunService;
import pumpup.infra.auth.ProjectAccess.ProjectOf;

import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): project membership — which [ProjectAccess] checks pass for the
/// owner,
/// a member, a user who is not a member and an org admin who is not a member, and the member filter in the run and
/// event searches.
class ProjectAccessTest extends BaseIntegrationTest {

  @Autowired
  ProjectAccess projectAccess;
  @Autowired
  ProjectService projectService;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  HitlSearchService searchService;

  private User owner;
  private User member;
  private User outsider;
  private User admin;
  private Project project;
  private Agent agent;
  private Run run;
  private Event event;

  /// One project made by `owner` with `member` added, holding an agent with one run and its `run_created` event.
  @BeforeEach
  void setUp() {
    var tenant = mkTenant("org_test", "Test Org");
    owner = mkUser(tenant, "owner");
    member = mkUser(tenant, "member");
    outsider = mkUser(tenant, "outsider");
    admin = mkUser(tenant, "admin");

    setUserAuth(owner, Role.MEMBER);
    var created = projectService.createProject("Ops", Project.DEFAULT_ICON, "", new Document(), List.of());
    project = projectService.updateMembers(created.id(), Set.of(owner.id(), member.id()));
    agent = agentService.createAgent(project.id(), "Demo", "", Steps.mkDefault(), new Document(), List.of());
    run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    event = eventRepository.findByRunIdOrderByIdAsc(run.id(), Limit.of(1)).getFirst();
  }

  /// The member check from the project and from each thing inside it.
  private void requireMemberEverywhere() {
    projectAccess.requireMember(project.id());
    projectAccess.requireMember(ProjectOf.AGENT, agent.id());
    projectAccess.requireMember(ProjectOf.RUN, run.id());
    projectAccess.requireMember(ProjectOf.EVENT, event.id());
  }

  /// The owner check from the project and from each thing inside it.
  private void requireOwnerEverywhere() {
    projectAccess.requireOwner(project.id());
    projectAccess.requireOwner(ProjectOf.AGENT, agent.id());
    projectAccess.requireOwner(ProjectOf.RUN, run.id());
  }

  /// A member passes the member checks and is refused the owner checks.
  @Test
  void aMemberSeesAndDoesNotOwn() {
    setUserAuth(member, Role.MEMBER);

    assertDoesNotThrow(this::requireMemberEverywhere);
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(project.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(ProjectOf.AGENT, agent.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(ProjectOf.RUN, run.id()));
  }

  /// The owner passes every check.
  @Test
  void theOwnerSeesAndOwns() {
    assertDoesNotThrow(this::requireMemberEverywhere);
    assertDoesNotThrow(this::requireOwnerEverywhere);
  }

  /// A user of the org who is not a member is refused on every check.
  @Test
  void aUserWhoIsNotAMemberIsRefused() {
    setUserAuth(outsider, Role.MEMBER);

    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(project.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(ProjectOf.AGENT, agent.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(ProjectOf.RUN, run.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(ProjectOf.EVENT, event.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(project.id()));
  }

  /// An org admin who is not a member is refused like any other user.
  @Test
  void anOrgAdminWhoIsNotAMemberIsRefused() {
    setUserAuth(admin, Role.ADMIN);

    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(ProjectOf.RUN, run.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(project.id()));
  }

  /// An agent, run or event id that names nothing is a 404; a project id that names nothing is refused.
  @Test
  void anUnknownIdIsNeverLetThrough() {
    var unknown = new ObjectId();

    assertThrows(ResourceNotFoundException.class, () -> projectAccess.requireMember(ProjectOf.AGENT, unknown));
    assertThrows(ResourceNotFoundException.class, () -> projectAccess.requireMember(ProjectOf.RUN, unknown));
    assertThrows(ResourceNotFoundException.class, () -> projectAccess.requireOwner(ProjectOf.RUN, unknown));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(unknown));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(unknown));
    assertThrows(ResourceNotFoundException.class, () -> projectAccess.requireMember(ProjectOf.EVENT, unknown));
  }

  /// Removing a member takes the project away from them at their next check; replacing the owners moves the
  /// owner checks.
  @Test
  void memberAndOwnerChangesApplyAtTheNextCheck() {
    projectService.updateMembers(project.id(), Set.of(owner.id()));
    setUserAuth(member, Role.MEMBER);
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireMember(ProjectOf.RUN, run.id()));

    setUserAuth(owner, Role.MEMBER);
    projectService.updateOwners(project.id(), _ -> Set.of(member.id()));
    assertThrows(AccessDeniedException.class, () -> projectAccess.requireOwner(project.id()),
        "the old owner no longer owns");
    assertDoesNotThrow(() -> projectAccess.requireMember(project.id()), "the old owner stays a member");

    setUserAuth(member, Role.MEMBER);
    assertDoesNotThrow(this::requireOwnerEverywhere);
  }

  /// With no project named, the run and event searches (page and total) hold only the caller's projects, for an org
  /// admin
  /// too. Naming a project the caller is not a member of is refused.
  @Test
  void searchesHoldOnlyTheCallersProjects() {
    setUserAuth(outsider, Role.MEMBER);
    var ownProject = projectService.createProject("Finance", Project.DEFAULT_ICON, "", new Document(), List.of());
    var ownAgent = agentService.createAgent(ownProject.id(), "Invoices", "", Steps.mkDefault(), new Document(),
        List.of());
    var ownRun = runService.createRun(ownAgent, "Invoice", RunData.empty(), new Origin.ManualOrigin());

    assertEquals(List.of(ownRun.id()), searchRuns(), "the other project's run is left out");
    var events = searchService.searchEvents(null, null, null, null, null, null, null, 0, 50);
    assertEquals(1, events.total(), "the total counts only the caller's projects");
    assertEquals(List.of(ownRun.id()), events.items().stream().map(Event::runId).toList());
    assertTrue(searchService.searchRuns(null, agent.id(), null, null, null).isEmpty(),
        "an agent filter does not open another project");
    assertThrows(AccessDeniedException.class, () -> searchService.searchRuns(project.id(), null, null, null, null));
    assertThrows(AccessDeniedException.class,
        () -> searchService.searchEvents(project.id(), null, null, null, null, null, null, 0, 50));
    assertEquals(List.of(ownProject.id()), projectService.findProjects().stream().map(Project::id).toList());

    setUserAuth(member, Role.MEMBER);
    assertEquals(List.of(run.id()), searchRuns());
    assertEquals(List.of(run.id()),
        searchService.searchRuns(project.id(), null, null, null, null).stream().map(Run::id).toList());
    assertEquals(1, searchService.searchEvents(null, null, null, null, null, null, null, 0, 50).total());

    setUserAuth(admin, Role.ADMIN);
    assertTrue(searchRuns().isEmpty());
    assertEquals(0, searchService.searchEvents(null, null, null, null, null, null, null, 0, 50).total());
    assertTrue(projectService.findProjects().isEmpty());
  }

  /// The ids of every run the caller's unfiltered search returns.
  private List<ObjectId> searchRuns() {
    return searchService.searchRuns(null, null, null, null, null).stream().map(Run::id).toList();
  }
}
