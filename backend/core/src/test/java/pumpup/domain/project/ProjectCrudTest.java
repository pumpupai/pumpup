package pumpup.domain.project;

import module java.base;

import jakarta.validation.ConstraintViolationException;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.SessionAttributes;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexInfo;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.hitl.EventIngestService;
import pumpup.domain.auth.AuthService;
import pumpup.common.auth.Role;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.common.Types.MetadataPatch;
import pumpup.domain.run.Event.Payload;
import pumpup.domain.run.EventRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.run.RunTypes.RunData;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.run.Run.Origin;
import pumpup.domain.integration.McpConnection;
import pumpup.domain.integration.McpConnectionRepository;
import pumpup.domain.integration.Secret;
import pumpup.domain.integration.SecretRepository;
import pumpup.domain.run.RunRepository;
import pumpup.domain.run.RunService;
import pumpup.domain.data.UploadClaimService;
import pumpup.domain.data.Upload.Owner;
import pumpup.infra.config.properties.UploadProps;
import pumpup.infra.auth.AuthUtils;

import static com.mongodb.client.model.Filters.eq;
import static com.mongodb.client.model.Updates.set;
import static org.junit.jupiter.api.Assertions.*;

/// Integration test (live Mongo, `@SpringBootTest`): project lifecycle — create (case-insensitive name uniqueness
/// in the tenant), partial edit, the shared context (instructions, metadata, files) and connection bindings
/// with the revision each write moves, the delete cascade through agents, runs, events and files, and the org
/// delete cascade.
class ProjectCrudTest extends BaseIntegrationTest {

  @Autowired
  ProjectService projectService;
  @Autowired
  AgentService agentService;
  @Autowired
  RunService runService;
  @Autowired
  EventIngestService ingest;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  RunRepository runRepository;
  @Autowired
  EventRepository eventRepository;
  @Autowired
  McpConnectionRepository mcpConnectionRepository;
  @Autowired
  SecretRepository secretRepository;
  @Autowired
  AuthService authService;
  @Autowired
  @Qualifier("agentSessionService")
  SessionService sessionService;
  @Autowired
  UploadClaimService uploadClaimService;
  @Autowired
  UploadProps props;
  @Autowired
  Clock clock;
  @Autowired
  MongoTemplate mongoTemplate;

  private Tenant tenant;

  /// Leaves an authenticated agent tenant ready for each test.
  @BeforeEach
  void setUp() {
    tenant = authAsAgent();
  }

  /// Create trims the name and keeps the icon; a case-variant of a taken name is refused by the unique index.
  @Test
  void createTrimsTheNameAndRefusesATakenOne() {
    var project = createProject(" Watch hunt ", "watch");

    assertEquals("Watch hunt", project.name());
    assertEquals("watch", project.icon());
    assertThrows(DuplicateKeyException.class, () -> createProject("WATCH hunt", Project.DEFAULT_ICON));
    assertEquals(1, projectRepository.findAll().size(), "the refused create inserts nothing");
  }

  /// The members of a project come back as users; a member id that names no user is left out.
  @Test
  void findsTheMembersAsUsers() {
    var tenant = tenantStore.get();
    var jane = mkUser(tenant, "jane");
    var raj = mkUser(tenant, "raj");
    mkUser(tenant, "sam");
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);

    var creator = AuthUtils.getPrincipal().userId();
    projectService.updateMembers(project.id(), Set.of(creator, jane.id(), raj.id(), new ObjectId()));

    var members = projectService.findMembers(project.id()).stream().map(user -> user.id())
        .collect(Collectors.toSet());
    assertEquals(Set.of(jane.id(), raj.id()), members, "the agent owner and the unknown id name no user");
  }

  /// The creator is the only owner and member; an owner change keeps the owners members, and a removed member leaves
  /// the owners.
  @Test
  void ownersAreAlwaysMembers() {
    var creator = AuthUtils.getPrincipal().userId();
    var tenant = tenantStore.get();
    var jane = mkUser(tenant, "jane").id();
    var raj = mkUser(tenant, "raj").id();

    var project = createProject("Watch hunt", Project.DEFAULT_ICON);
    assertEquals(Set.of(creator), project.owners());
    assertEquals(Set.of(creator), project.members());

    var shared = projectService.updateOwners(project.id(), _ -> Set.of(jane, raj));
    assertEquals(Set.of(jane, raj), shared.owners());
    assertEquals(Set.of(creator, jane, raj), shared.members(), "the new owner becomes a member");

    var left = projectService.updateMembers(project.id(), Set.of(creator, raj));
    assertEquals(Set.of(raj), left.owners(), "the removed member leaves the owners");
    assertFalse(left.members().contains(jane), "and the members");
    assertEquals(left.owners(), projectRepository.findByIdThrow(project.id()).owners(), "persisted");
  }

  /// An id that names no user of this org is dropped from a member update and refused as an owner.
  @Test
  void onlyOrgUsersBecomeMembersOrOwners() {
    var creator = AuthUtils.getPrincipal().userId();
    var outsider = new ObjectId();
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);

    var staffed = projectService.updateMembers(project.id(), Set.of(creator, outsider));
    assertEquals(Set.of(creator), staffed.members(), "the outsider is dropped");

    assertThrows(ValidationException.class, () -> projectService.updateOwners(project.id(), _ -> Set.of(outsider)));
    assertEquals(Set.of(creator), projectRepository.findByIdThrow(project.id()).owners(), "the owners are unchanged");
  }

  /// The last owner cannot be removed.
  @Test
  void lastOwnerStays() {
    var creator = AuthUtils.getPrincipal().userId();
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);

    assertThrows(ValidationException.class, () -> projectService.updateOwners(project.id(), _ -> Set.of()));
    assertThrows(ValidationException.class, () -> projectService.updateMembers(project.id(), Set.of()));
    assertEquals(Set.of(creator), projectRepository.findByIdThrow(project.id()).owners(), "the owner is unchanged");
  }

  /// A deleted user leaves the owners and members of every project; a project they solely owned keeps no owner.
  @Test
  void deletedUserLeavesTheProjects() {
    var jane = mkUser(tenant, "jane");
    var raj = mkUser(tenant, "raj");
    var shared = createProject("Watch hunt", Project.DEFAULT_ICON);
    projectService.updateOwners(shared.id(), _ -> Set.of(jane.id(), raj.id()));
    setUserAuth(jane, Role.MEMBER);
    var solo = createProject("Invoices", Project.DEFAULT_ICON);

    authService.deleteUser(jane.extId());

    var sharedAfter = projectRepository.findByIdThrow(shared.id());
    assertEquals(Set.of(raj.id()), sharedAfter.owners());
    assertFalse(sharedAfter.members().contains(jane.id()));
    var soloAfter = projectRepository.findByIdThrow(solo.id());
    assertEquals(Set.of(), soloAfter.owners(), "no owner until an admin takes it over");
    assertEquals(Set.of(), soloAfter.members());
  }

  /// Update is partial — a null part is unchanged — and a rename onto another project's name is refused.
  @Test
  void updateIsPartialAndRefusesATakenName() {
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);
    createProject("Invoices", Project.DEFAULT_ICON);

    var renamed = projectService.updateProject(project.id(), " Watch search ", null, null, List.of(), List.of());
    assertEquals("Watch search", renamed.name());
    assertEquals(Project.DEFAULT_ICON, renamed.icon(), "a null icon leaves it as it was");

    var iconed = projectService.updateProject(project.id(), null, "watch", null, List.of(), List.of());
    assertEquals("Watch search", iconed.name(), "a null name leaves the rename in place");
    assertEquals("watch", iconed.icon());
    assertThrows(ConstraintViolationException.class,
        () -> projectService.updateProject(project.id(), null, "🔍", null, List.of(), List.of()),
        "an emoji is not a Lucide name");

    assertThrows(DuplicateKeyException.class,
        () -> projectService.updateProject(project.id(), "INVOICES", null, null, List.of(), List.of()));
  }

  /// Deleting a project deletes its agents with their runs and events, and leaves another project's alone.
  @Test
  void deleteCascadesAgentsRunsAndEvents() {
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);
    var kept = createProject("Invoices", Project.DEFAULT_ICON);
    var search = createAgentWithRun(project, "Search");
    var buy = createAgentWithRun(project, "Buy");
    var other = createAgentWithRun(kept, "Search");

    projectService.deleteProject(project.id());

    assertTrue(projectRepository.findById(project.id()).isEmpty());
    assertTrue(agentRepository.findByProjectId(project.id()).isEmpty(), "agents cascade");
    for (var agent : List.of(search, buy)) {
      assertTrue(runRepository.findByAgentId(agent.id()).isEmpty(), "runs cascade");
      assertTrue(eventRepository.findByAgentIdOrderByTimestampDesc(agent.id()).isEmpty(), "events cascade");
    }
    assertEquals(List.of(other), agentRepository.findByProjectId(kept.id()), "the other project keeps its agent");
    assertEquals(1, runRepository.findByAgentId(other.id()).size());
  }

  /// Create stores the shared context at version 1; an instructions edit and a metadata patch each move the
  /// revision, and a null instructions leaves them as they were.
  @Test
  void sharedContextWritesMoveTheVersion() {
    var metadata = new Document("customer", "Acme");
    var project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "Only buy under 5,000 USD.",
        metadata, List.of());
    assertEquals("Only buy under 5,000 USD.", project.instructions());
    assertEquals(metadata, project.metadata());
    assertEquals(1, project.version());

    var edited = projectService.updateProject(project.id(), null, null, "Only buy under 4,000 USD.", List.of(),
        List.of());
    assertEquals("Only buy under 4,000 USD.", edited.instructions());
    assertEquals(2, edited.version());

    var patch = new MetadataPatch(new Document("region", "EU"), new Document(), List.of("customer"));
    var patched = projectService.updateMetadata(project.id(), patch);
    assertEquals(new Document("region", "EU"), patched.metadata());
    assertEquals("Only buy under 4,000 USD.", patched.instructions());
    assertEquals(3, patched.version());
  }

  /// A bad `env` entry is refused on create and on a metadata patch, and the refused patch changes nothing.
  @Test
  void badEnvMetadataIsRefused() {
    var badName = new Document("env", new Document("my var", "x"));
    assertThrows(ValidationException.class,
        () -> projectService.createProject("Bad", Project.DEFAULT_ICON, "", badName, List.of()));

    var project = createProject("Watch hunt", Project.DEFAULT_ICON);
    var patch = new MetadataPatch(badName, new Document(), List.of());
    assertThrows(ValidationException.class, () -> projectService.updateMetadata(project.id(), patch));
    var unchanged = projectRepository.findByIdThrow(project.id());
    assertTrue(unchanged.metadata().isEmpty());
    assertEquals(1, unchanged.version());
  }

  /// A file given at create is claimed for the project; attach adds one, a removal by name and a detach each
  /// release the upload for the sweep, and every file write moves the revision.
  @Test
  void filesAreClaimedForTheProjectAndReleasedWhenRemoved() {
    var rules = seedUpload(tenant.id());
    var prices = seedUpload(tenant.id());
    var project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "", new Document(),
        List.of(new Attachment(rules.id(), "rules.md")));
    var claimed = uploadRepository.findById(rules.id()).orElseThrow();
    assertNull(claimed.expiresAt(), "orphan deadline cleared on claim");
    assertEquals(new Owner.Project(project.id()), claimed.owner());

    var attached = projectService.attachFiles(project.id(), List.of(new Attachment(prices.id(), "prices.csv")));
    assertEquals(List.of("rules.md", "prices.csv"), attached.files().stream().map(Types.Attachment::label).toList());
    assertEquals(2, attached.version());
    assertEquals(new Owner.Project(project.id()), uploadRepository.findById(prices.id()).orElseThrow().owner());

    var removed = projectService.updateProject(project.id(), null, null, null, List.of(), List.of("rules.md"));
    assertEquals(List.of(new Attachment(prices.id(), "prices.csv")), removed.files());
    assertEquals(3, removed.version());
    assertReleased(rules.id());
    assertThrows(ValidationException.class,
        () -> projectService.updateProject(project.id(), null, null, null, List.of(), List.of("rules.md")),
        "a name that is not on the project is refused");

    var detached = projectService.detachFile(project.id(), prices.id());
    assertTrue(detached.files().isEmpty());
    assertEquals(4, detached.version());
    assertReleased(prices.id());
  }

  /// An upload a project holds cannot also go on an agent or a run.
  @Test
  void anUploadClaimedByAProjectIsNotClaimableAgain() {
    var upload = seedUpload(tenant.id());
    var file = new Attachment(upload.id(), "rules.md");
    var project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "", new Document(),
        List.of(file));
    var agent = agentService.createAgent(project.id(), "Search", "", Steps.mkDefault(), new Document(),
        List.of());

    assertThrows(ValidationException.class, () -> agentService.attachFiles(agent.id(), List.of(file)));
    var runOwner = new Owner.Run(new ObjectId(), new ObjectId());
    assertThrows(ValidationException.class, () -> uploadClaimService.claim(upload.id(), runOwner));
    assertEquals(new Owner.Project(project.id()), uploadRepository.findById(upload.id()).orElseThrow().owner());
  }

  /// Deleting a project releases its own file uploads.
  @Test
  void deleteReleasesTheProjectFiles() {
    var upload = seedUpload(tenant.id());
    var project = projectService.createProject("Watch hunt", Project.DEFAULT_ICON, "", new Document(),
        List.of(new Attachment(upload.id(), "rules.md")));

    projectService.deleteProject(project.id());

    assertReleased(upload.id());
  }

  /// Binding connections stores the ids and moves the revision — the agents' tools changed. A made-up
  /// id is refused, and the binding stays as it was.
  @Test
  void updateConnectionsSetsTheIdsAndRejectsUnknownOnes() {
    var project = createProject("Watch hunt", Project.DEFAULT_ICON);
    var linear = seedConnection("linear");
    var notion = seedConnection("notion");

    var bound = projectService.updateMcpConnections(project.id(), _ -> Set.of(linear.id(), notion.id()));
    assertEquals(Set.of(linear.id(), notion.id()), bound.mcpConnections());
    assertEquals(2, bound.version());

    assertThrows(ValidationException.class,
        () -> projectService.updateMcpConnections(project.id(), _ -> Set.of(linear.id(), new ObjectId())));
    assertEquals(Set.of(linear.id(), notion.id()), projectRepository.findByIdThrow(project.id()).mcpConnections());
    assertEquals(Set.of(), projectService.updateMcpConnections(project.id(), _ -> Set.of()).mcpConnections());
  }

  /// The upload has no owner and its orphan deadline is back, so the sweep deletes it.
  private void assertReleased(ObjectId uploadId) {
    var released = uploadRepository.findById(uploadId).orElseThrow();
    assertNull(released.owner());
    assertEquals(clock.instant().plus(props.orphanTtl()), released.expiresAt());
  }

  /// A `PENDING` connection row — binding reads only its id.
  private McpConnection seedConnection(String label) {
    var connection = McpConnection.createWithOAuth(label, label, "https://mcp.%s.test/mcp".formatted(label),
        new ObjectId());
    return mcpConnectionRepository.insert(connection);
  }

  /// A project with a name and an icon and no shared context.
  private Project createProject(String name, String icon) {
    return projectService.createProject(name, icon, "", new Document(), List.of());
  }

  /// An agent in the project with one run and one note on it.
  private Agent createAgentWithRun(Project project, String name) {
    var agent = agentService.createAgent(project.id(), name, "", Steps.mkDefault(), new Document(), List.of());
    var run = runService.createRun(agent, "Case", RunData.empty(), new Origin.ManualOrigin());
    ingest.ingest(agent, run.id(), Types.Actor.AGENT, new Payload.Note("seed", false), null);
    return agent;
  }
}
