package pumpup.core.assistant;

import module java.base;

import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.auth.Tenant;
import pumpup.domain.common.Types;
import pumpup.domain.project.Agent;
import pumpup.domain.project.AgentRepository;
import pumpup.domain.project.AgentService;
import pumpup.domain.project.ProjectTypes.Step;
import pumpup.domain.project.ProjectTypes.StepGroup;
import pumpup.domain.project.ProjectTypes.Steps;
import pumpup.domain.project.Project;
import pumpup.domain.project.ProjectRepository;
import pumpup.domain.common.Types.Attachment;
import pumpup.domain.data.Upload;
import pumpup.external.GitHubSkills;
import pumpup.infra.auth.AuthUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

/// The text tools read, write, edit, copy and delete the project's and its agents' instructions and files by path,
/// and read the org's skills' files.
class TextToolsTest extends BaseIntegrationTest {

  @Autowired
  TextTools textTools;
  @Autowired
  ProjectRepository projectRepository;
  @Autowired
  AgentRepository agentRepository;
  @Autowired
  AgentService agentService;
  @MockitoBean
  GitHubSkills gitHubSkills;
  @TempDir
  Path repoDir;

  private Tenant tenant;
  private Project project;
  private Agent demo;
  private ToolContext ctx;

  /// Seed the chat's project with one agent, and the Pump Up repo with one skill that has a script.
  @BeforeEach
  void setUp() throws IOException {
    tenant = authAsAgent();
    var userId = AuthUtils.getPrincipal().userId();
    project = projectRepository.insert(Project.create("Ops", Project.DEFAULT_ICON, userId));
    demo = agentRepository.insert(Agent.create(project.id(), "Demo"));
    ctx = new ToolContext(Map.of(ProjectBuildTools.CTX_PROJECT, project));
    var skill = repoDir.resolve("marketing/seo-and-geo-growth-engine");
    Files.createDirectories(skill.resolve("scripts"));
    Files.writeString(skill.resolve("SKILL.md"), "---\nname: seo\ndescription: Grows search traffic\n---\n");
    Files.writeString(skill.resolve("scripts/audit.py"), "print('audit')");
    doReturn(repoDir).when(gitHubSkills).findRepo(eq("pumpupai"), eq("agentic-company-skills"), any());
  }

  /* Instructions */

  /// Edit replaces exact text in the project's, an agent's or a step's instructions and leaves the rest; each write
  /// moves
  /// the revision, and a step edit keeps the checklist and the other steps.
  @Test
  void editsInstructionsByExactReplacement() {
    textTools.writeText("instructions/project.md", "Price cap: 1500. Be plain.", ctx);
    textTools.editText("instructions/project.md", "1500", "2000", null, ctx);
    textTools.editText("instructions/project.md", " Be plain.", "", null, ctx);
    assertEquals("Price cap: 2000.", projectRepository.findByIdThrow(project.id()).instructions());

    var agentPath = "instructions/%s.md".formatted(demo.id());
    textTools.writeText(agentPath, "One run is one order.", ctx);
    textTools.editText(agentPath, "order", "refund", null, ctx);
    var edited = agentRepository.findByIdThrow(demo.id());
    assertEquals("One run is one refund.", edited.instructions());
    assertEquals(3, edited.version(), "each write moves the revision");

    var ids = Steps.mkStepIds(2);
    var steps = new Steps(ids.get(0), List.of(
        new Step(ids.get(0), "Check", Types.Actor.AGENT, StepGroup.READY, new LinkedHashSet<>(List.of(ids.get(1))),
            "Check the order.",
            List.of("Checked")),
        new Step(ids.get(1), "Done", Types.Actor.AGENT, StepGroup.COMPLETE, new LinkedHashSet<>(), "Order closed.",
            List.of())));
    agentService.updateSteps(demo.id(), steps, Map.of());
    var stepPath = "instructions/%s/%s.md".formatted(demo.id(), ids.get(0));
    assertEquals(TextWindow.read(stepPath, "Check the order.", null, null),
        textTools.readText(stepPath, null, null, ctx));
    textTools.editText(stepPath, "order", "refund", null, ctx);
    var stepped = agentRepository.findByIdThrow(demo.id()).steps();
    assertEquals("Check the refund.", stepped.stepOf(ids.get(0)).instructions());
    assertEquals(List.of("Checked"), stepped.stepOf(ids.get(0)).checklist(), "the checklist stays");
    assertEquals(steps.steps().get(1), stepped.stepOf(ids.get(1)), "the other step is unchanged");
  }

  /// Edit refuses empty text, text it cannot find or find once, an unchanged replacement, an unknown step or path, and
  /// deleting
  /// instructions; nothing changes. replace_all replaces every occurrence.
  @Test
  void editRefusesMissingOrRepeatedText() {
    var path = "instructions/%s.md".formatted(demo.id());
    textTools.writeText(path, "Ask first. Ask again.", ctx);
    var unknownStep = "instructions/%s/zzzz.md".formatted(demo.id());
    assertAll(
        () -> assertThrows(ValidationException.class, () -> textTools.editText(path, "ghost", "x", null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.editText(path, "Ask", "Tell", null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.editText(path, "Ask", "Ask", true, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.editText(path, "", "x", true, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.editText(unknownStep, "x", "y", null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.readText("instructions/a/b/c.md", null, null,
            ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.deleteText(path, ctx)));
    assertEquals("Ask first. Ask again.", agentRepository.findByIdThrow(demo.id()).instructions());

    textTools.editText(path, "Ask", "Tell", true, ctx);
    assertEquals("Tell first. Tell again.", agentRepository.findByIdThrow(demo.id()).instructions());
  }

  /* Files */

  /// Write adds a file or replaces one of the same name and releases its old upload; delete removes it and releases
  /// the upload; an unknown name is refused.
  @Test
  void writesReplacesAndDeletesFiles() {
    var aPath = "agent/%s/a.py".formatted(demo.id());
    var bPath = "agent/%s/b.py".formatted(demo.id());
    textTools.writeText(aPath, "v1", ctx);
    textTools.writeText(bPath, "b", ctx);
    assertEquals(List.of("a.py", "b.py"), findFileNames(demo.id()));
    var oldA = findFileUpload(demo.id(), "a.py");
    var oldB = findFileUpload(demo.id(), "b.py");

    textTools.writeText(aPath, "v2", ctx);
    textTools.deleteText(bPath, ctx);
    assertEquals(List.of("a.py"), findFileNames(demo.id()));
    assertEquals(TextWindow.read(aPath, "v2", null, null), textTools.readText(aPath, null, null, ctx));
    assertNull(uploadRepository.findById(oldA.id()).orElseThrow().owner(), "replaced → released");
    assertNull(uploadRepository.findById(oldB.id()).orElseThrow().owner(), "deleted → released");

    textTools.writeText("project/rates.py", "rates", ctx);
    assertEquals(TextWindow.read("project/rates.py", "rates", null, null),
        textTools.readText("project/rates.py", null, null, ctx));
    textTools.deleteText("project/rates.py", ctx);
    assertTrue(projectRepository.findByIdThrow(project.id()).files().isEmpty());
    assertThrows(ValidationException.class, () -> textTools.deleteText("project/rates.py", ctx));
  }

  /// The names of the agent's files, as stored.
  private List<String> findFileNames(ObjectId agentId) {
    var agent = agentRepository.findByIdThrow(agentId);
    return agent.files().stream().map(Types.Attachment::label).toList();
  }

  /// The upload behind an agent file, by its name.
  private Upload findFileUpload(ObjectId agentId, String name) {
    var agent = agentRepository.findByIdThrow(agentId);
    var file = Types.Attachment.findByLabel(agent.files(), name);
    return uploadRepository.findByIdThrow(file.uploadId());
  }

  /// A read of a name not on the agent or of a non-text file is refused.
  @Test
  void readRefusesUnknownAndNonTextFiles() {
    var image = seedUpload(tenant.id());
    agentService.attachFiles(demo.id(), List.of(new Attachment(image.id(), "logo.png")));
    var ghost = "agent/%s/ghost.py".formatted(demo.id());
    var logo = "agent/%s/logo.png".formatted(demo.id());
    assertAll(
        () -> assertThrows(ValidationException.class, () -> textTools.readText(ghost, null, null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.readText(logo, null, null, ctx)));
  }

  /// A reference reads from the backend's own `ref/`; an unknown one, a write and a delete are refused.
  @Test
  void readsAReferenceReadOnly() {
    var text = textTools.readText("ref/pumpup.md", null, null, ctx);

    assertTrue(text.contains("area: AttachArea = 'OUTPUT'"), text);
    assertAll(
        () -> assertThrows(ValidationException.class, () -> textTools.readText("ref/ghost.md", null, null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.writeText("ref/pumpup.md", "x", ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.deleteText("ref/pumpup.md", ctx)));
  }

  /* Skills */

  /// A skill's file reads at `skill/<key>/<path>`; an unknown skill, a path out of the skill, a write and a delete are
  /// refused.
  @Test
  void readsASkillFileReadOnly() {
    var path = "skill/seo-and-geo-growth-engine/scripts/audit.py";

    assertEquals(TextWindow.read(path, "print('audit')", null, null), textTools.readText(path, null, null, ctx));
    assertAll(
        () -> assertThrows(ValidationException.class, () -> textTools.readText("skill/ghost/SKILL.md", null, null,
            ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.readText(
            "skill/seo-and-geo-growth-engine/../../SKILL.md", null, null, ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.writeText(path, "x", ctx)),
        () -> assertThrows(ValidationException.class, () -> textTools.deleteText(path, ctx)));
  }

  /// copyFile puts a skill's script on an agent as it is; a copy to a skill is refused.
  @Test
  void copiesASkillScriptIntoAnAgent() {
    var from = "skill/seo-and-geo-growth-engine/scripts/audit.py";
    var to = "agent/%s/audit.py".formatted(demo.id());

    textTools.copyFile(from, to, ctx);

    assertEquals(List.of("audit.py"), findFileNames(demo.id()));
    assertEquals(TextWindow.read(to, "print('audit')", null, null), textTools.readText(to, null, null, ctx));
    assertThrows(ValidationException.class, () -> textTools.copyFile(to, from, ctx));
  }
}
