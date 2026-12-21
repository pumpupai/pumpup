package pumpup.core.skill;

import module java.base;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.FileSystemUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import pumpup.BaseIntegrationTest;
import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.core.skill.SkillService.CuratedSkill;
import pumpup.domain.integration.SkillTypes.CustomSkill;
import pumpup.domain.integration.SkillTypes.GitHubLocation;
import pumpup.external.GitHubSkills;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

/// The org's library over the committed catalog: Pump Up skills on by default, the admin's choices overriding it,
/// custom skills added by repo URL and name against a fake repo on disk, with the decline cases, and the files the
/// assistant reads.
class SkillServiceTest extends BaseIntegrationTest {

  /// A Pump Up skill (on by default) and a third-party one (off by default), both in the catalog.
  static final String PUMP_UP = "seo-and-geo-growth-engine";
  static final String THIRD_PARTY = "copywriting";
  static final String REPO = "https://github.com/acme/tools";
  static final GitHubLocation INVOICE_CHECK = new GitHubLocation("acme", "tools", "skills/invoice-check");

  @Autowired
  SkillService service;
  @MockitoBean
  GitHubSkills gitHubSkills;
  @TempDir
  Path repoDir;

  @BeforeEach
  void setUp() throws IOException {
    var tenant = mkTenant("org_test", "Test Org");
    authAsUser(tenant, "admin@test.dev", "Admin");
    writeSkill("invoice-check", "description: Checks invoices\n", "scripts/check.py");
    writeSkill("no-description", "", "notes.md");
    writeSkill("shell-tool", "description: Runs a shell script\n", "scripts/run.sh");
    writeSkill(PUMP_UP, "description: Clashes with the catalog\n", "notes.md");
    doThrow(new IOException("no such repo")).when(gitHubSkills).findRepo(anyString(), anyString(), any());
    doReturn(repoDir).when(gitHubSkills).findRepo(eq("acme"), eq("tools"), any());
  }

  /// `skills/<name>/SKILL.md` with the frontmatter `name` and `extraFrontMatter`, plus one other file.
  void writeSkill(String name, String extraFrontMatter, String otherFile) throws IOException {
    var folder = repoDir.resolve("skills").resolve(name);
    Files.createDirectories(folder.resolve(otherFile).getParent());
    Files.writeString(folder.resolve("SKILL.md"), "---\nname: %s\n%s---\n\nBody.\n".formatted(name, extraFrontMatter));
    Files.writeString(folder.resolve(otherFile), "x");
  }

  @Test
  void pumpUpSkillsAreOnByDefault() {
    assertTrue(isCuratedOn(PUMP_UP));
    assertFalse(isCuratedOn(THIRD_PARTY));
    assertTrue(service.listEnabled().containsKey(PUMP_UP));
    assertFalse(service.listEnabled().containsKey(THIRD_PARTY));
  }

  @Test
  void theAdminsChoiceOverridesTheDefault() {
    service.setCurated(PUMP_UP, false);
    service.setCurated(THIRD_PARTY, true);
    assertFalse(service.listEnabled().containsKey(PUMP_UP));
    assertTrue(service.listEnabled().containsKey(THIRD_PARTY));

    service.setCurated(PUMP_UP, true);
    assertTrue(isCuratedOn(PUMP_UP));
  }

  @Test
  void setCuratedRefusesAKeyNotInTheCatalog() {
    assertThrows(ResourceNotFoundException.class, () -> service.setCurated("not-a-skill", true));
  }

  /// Whether `listCurated` has the catalog skill `key` on.
  boolean isCuratedOn(String key) {
    return service.listCurated().stream().filter(c -> c.entry().key().equals(key)).findFirst()
        .map(CuratedSkill::enabled).orElseThrow();
  }

  @Test
  void addsASkillByItsFolderOrFrontMatterName() throws IOException {
    var expected = new CustomSkill("invoice-check", INVOICE_CHECK);
    assertEquals(expected, service.addCustom(REPO, "invoice-check"));
    assertEquals(List.of(expected), service.listCustom());
    assertEquals(INVOICE_CHECK, service.listEnabled().lastEntry().getValue());

    // a SKILL.md name that differs from the folder's: the key stays the folder name
    var folder = repoDir.resolve("skills/pdf-tools");
    Files.createDirectories(folder);
    Files.writeString(folder.resolve("SKILL.md"), "---\nname: pdf\ndescription: Reads PDFs\n---\n\nBody.\n");
    assertEquals("pdf-tools", service.addCustom(REPO, "pdf").key());
  }

  @Test
  void addCustomDeclinesWhatItCannotUse() {
    // not a GitHub repo URL
    assertDeclined("https://gitlab.com/acme/tools", "invoice-check", "Paste a GitHub repository URL");
    assertDeclined("https://github.com/acme/tools/tree/main/skills/invoice-check", "invoice-check",
        "Paste a GitHub repository URL");
    // no such repo, no such skill, a skill without a description
    assertDeclined("https://github.com/acme/missing", "invoice-check", "Could not read that skill");
    assertDeclined(REPO, "nope", "No skill named nope");
    assertDeclined(REPO, "no-description", "No skill named no-description");
    // scripts we cannot run, a key the catalog has
    assertDeclined(REPO, "shell-tool", "scripts/run.sh");
    assertDeclined(REPO, PUMP_UP, "already in the library");
    // a key the org already has
    service.addCustom(REPO, "invoice-check");
    assertDeclined(REPO, "invoice-check", "already in the library");
    assertEquals(1, service.listCustom().size());
  }

  /// `addCustom` refuses with a message containing `message`.
  void assertDeclined(String url, String name, String message) {
    var e = assertThrows(ValidationException.class, () -> service.addCustom(url, name));
    assertTrue(e.getMessage().contains(message), e.getMessage());
  }

  @Test
  void removeCustomRefusesAnUnknownKey() {
    assertThrows(ResourceNotFoundException.class, () -> service.removeCustom("invoice-check"));
  }

  /* The assistant */

  /// readFile reads a file of an enabled skill; an unknown or disabled skill, a path out of the skill and a missing
  /// file are refused.
  @Test
  void readFileStaysInTheSkill() {
    service.addCustom(REPO, "invoice-check");

    assertEquals("x", service.readFile("invoice-check", "scripts/check.py"));
    assertAll(
        () -> assertThrows(ValidationException.class, () -> service.readFile("shell-tool", "scripts/run.sh")),
        () -> assertThrows(ValidationException.class,
            () -> service.readFile("invoice-check", "../shell-tool/SKILL.md")),
        () -> assertThrows(ValidationException.class, () -> service.readFile("invoice-check", "/etc/hosts")),
        () -> assertThrows(ValidationException.class, () -> service.readFile("invoice-check", "ghost.py")));
  }

  /// listSkillFolders gives each enabled skill's folder; one whose repo fails to download or whose folder is gone is
  /// left out.
  @Test
  void listSkillFoldersLeavesOutWhatItCannotRead() throws IOException {
    service.addCustom(REPO, "invoice-check");
    var folder = repoDir.resolve("skills/invoice-check");

    // the Pump Up skills are on, but their repo fails to download
    assertEquals(Map.of("invoice-check", folder), service.listSkillFolders());
    FileSystemUtils.deleteRecursively(folder);
    assertEquals(Map.of(), service.listSkillFolders());
  }
}
