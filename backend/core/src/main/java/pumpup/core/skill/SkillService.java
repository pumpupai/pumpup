package pumpup.core.skill;

import module java.base;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springaicommunity.agent.tools.SkillsTool.Skill;
import org.springaicommunity.agent.utils.Skills;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import pumpup.common.exceptions.Exceptions.ResourceNotFoundException;
import pumpup.common.exceptions.Exceptions.ValidationException;
import pumpup.domain.integration.IntegrationService;
import pumpup.domain.integration.SkillTypes.CustomSkill;
import pumpup.domain.integration.SkillTypes.GitHubLocation;
import pumpup.domain.integration.SkillTypes.SkillSettings;
import pumpup.external.GitHubSkills;

/// The org's skills library: the curated catalog with the admin's choices, its custom skills, and each skill's
/// folder from GitHub.
@Slf4j
@Service
@RequiredArgsConstructor
public class SkillService {

  /// Every curated skill, in the awesome list's order; committed, so it changes on deploy.
  private static final List<CatalogEntry> CATALOG = JsonMapper.shared()
      .readValue(SkillService.class.getResourceAsStream("/skills/catalog.json"), new TypeReference<>() {
      });
  private static final Pattern REPO_URL = Pattern.compile(
      "^https?://(?:www\\.)?github\\.com/([^/]+)/([^/]+?)(?:\\.git)?/?$");

  private final IntegrationService integrationService;
  private final GitHubSkills gitHubSkills;

  /// One curated skill, from `skills/catalog.json` (built by `backend/scripts/skills-catalog.py`).
  ///
  /// @param key The skill's id everywhere: its folder name, unique across the catalog.
  /// @param summary What the UI shows a person; the model reads the skill's own frontmatter description instead.
  /// @param team The awesome list's section heading, which the UI tabs by.
  /// @param icon The team's Lucide icon name.
  public record CatalogEntry(String key, String name, String author, String summary, List<String> tags, String team,
      String icon, GitHubLocation location) {

    /// On for an org that has not turned it off: the Pump Up skills.
    public boolean defaultOn() {
      return author.equals("Pump Up");
    }
  }

  /// A catalog entry with whether the org has it on.
  public record CuratedSkill(CatalogEntry entry, boolean enabled) {
  }

  /* ---- the library ---- */

  /// The skills the org's assistants can use, by key: the enabled curated ones in catalog order, then the custom ones.
  public SequencedMap<String, GitHubLocation> listEnabled() {
    var settings = integrationService.findSkillSettings();
    var enabled = new LinkedHashMap<String, GitHubLocation>();
    CATALOG.stream().filter(e -> isOn(settings, e)).forEach(e -> enabled.put(e.key(), e.location()));
    settings.custom().forEach(s -> enabled.put(s.key(), s.location()));
    return enabled;
  }

  /// Every catalog entry with whether the org has it on.
  public List<CuratedSkill> listCurated() {
    var settings = integrationService.findSkillSettings();
    return CATALOG.stream().map(e -> new CuratedSkill(e, isOn(settings, e))).toList();
  }

  /// Whether the org has the catalog skill on: the admin's choice, else the catalog default.
  private static boolean isOn(SkillSettings settings, CatalogEntry entry) {
    return settings.choices().getOrDefault(entry.key(), entry.defaultOn());
  }

  /// The org's custom skills, oldest first.
  public List<CustomSkill> listCustom() {
    return integrationService.findSkillSettings().custom();
  }

  /// Turns a catalog skill on or off for the org; 404 for a key not in the catalog.
  public void setCurated(String key, boolean on) {
    if (CATALOG.stream().noneMatch(e -> e.key().equals(key)))
      throw new ResourceNotFoundException("Unknown skill: %s".formatted(key));
    integrationService.setSkillChoice(key, on);
  }

  /// Adds a custom skill: a GitHub repo URL and the skill's name (its folder name or its frontmatter name).
  /// Declines, with a message the admin reads, a skill we cannot find or run, or a taken key.
  public CustomSkill addCustom(String url, String name) {
    try {
      var location = findSkill(url, name);
      var key = location.folderName();
      var taken = CATALOG.stream().anyMatch(e -> e.key().equals(key))
          || listCustom().stream().anyMatch(s -> s.key().equals(key));
      if (taken)
        throw new ValidationException("A skill named %s is already in the library.".formatted(key));
      var nonPython = listFiles(location).stream().filter(f -> f.startsWith("scripts/") && !f.endsWith(".py"))
          .toList();
      if (!nonPython.isEmpty())
        throw new ValidationException("%s has scripts that are not Python (%s). Pump Up runs Python scripts only."
            .formatted(key, String.join(", ", nonPython)));
      var skill = new CustomSkill(key, location);
      integrationService.addCustomSkill(skill);
      return skill;
    } catch (IOException e) {
      throw new ValidationException("Could not read that skill from GitHub: %s".formatted(e.getMessage()));
    }
  }

  /// The named skill in the repo at the URL, among the repo's skills that have a name and a description.
  private GitHubLocation findSkill(String url, String name) throws IOException {
    var repoUrl = REPO_URL.matcher(url);
    if (!repoUrl.matches())
      throw new ValidationException("Paste a GitHub repository URL, such as https://github.com/owner/repo.");
    var owner = repoUrl.group(1);
    var repo = repoUrl.group(2);
    // always a new download: the admin may have just pushed the skill
    var repoDir = gitHubSkills.findRepo(owner, repo, Duration.ZERO);
    Function<Skill, GitHubLocation> toLocation = s -> new GitHubLocation(owner, repo,
        repoDir.relativize(Path.of(s.basePath())).toString());
    return Skills.loadDirectory(repoDir.toString()).stream()
        .filter(s -> s.frontMatter().get("name") != null && s.frontMatter().get("description") != null)
        .filter(s -> name.equals(s.frontMatter().get("name")) || toLocation.apply(s).folderName().equals(name))
        .map(toLocation)
        .findFirst()
        .orElseThrow(() -> new ValidationException("No skill named %s with a description in that repository."
            .formatted(name)));
  }

  /// Every file of the skill, relative to its folder.
  private List<String> listFiles(GitHubLocation location) throws IOException {
    var folder = findFolder(location);
    try (var paths = Files.walk(folder)) {
      return paths.filter(Files::isRegularFile).map(p -> folder.relativize(p).toString()).toList();
    }
  }

  /// Removes a custom skill; 404 when the org has none with that key.
  public void removeCustom(String key) {
    if (listCustom().stream().noneMatch(s -> s.key().equals(key)))
      throw new ResourceNotFoundException("Unknown custom skill: %s".formatted(key));
    integrationService.removeCustomSkill(key);
  }

  /* ---- the assistant ---- */

  /// The enabled skills' local folders, by key; a skill whose repo fails to download, or whose folder is gone from
  /// it, is left out.
  public SequencedMap<String, Path> listSkillFolders() {
    var folders = new LinkedHashMap<String, Path>();
    listEnabled().forEach((key, location) -> {
      try {
        var folder = findFolder(location);
        // the turn goes on without it; SkillsTool would fail the whole turn on a missing folder
        switch (Files.isDirectory(folder)) {
          case true -> folders.put(key, folder);
          case false -> log.warn("Skill {} left out: {} is not in its repo", key, location.path());
        }
      } catch (IOException e) {
        log.warn("Skill {} left out: {}", key, e.getMessage());
      }
    });
    return folders;
  }

  /// The text of `path` in the enabled skill `key`; an unknown skill, a path outside its folder, or a missing or
  /// non-text file is refused.
  public String readFile(String key, String path) {
    var location = listEnabled().get(key);
    if (location == null)
      throw new ValidationException("Unknown skill: %s".formatted(key));
    try {
      var folder = findFolder(location);
      var file = folder.resolve(path).normalize();
      // a `..` in the path must not reach outside the skill
      if (!file.startsWith(folder))
        throw new ValidationException("Not a file of skill %s: %s".formatted(key, path));
      return Files.readString(file);
    } catch (IOException _) {
      // the exception names the host path, which the model must not see
      throw new ValidationException("No text file %s in skill %s".formatted(path, key));
    }
  }

  /// The skill's local folder, its repo downloaded when missing or stale.
  private Path findFolder(GitHubLocation location) throws IOException {
    var repoDir = gitHubSkills.findRepo(location.owner(), location.repo(), GitHubSkills.MAX_AGE);
    return repoDir.resolve(location.path()).normalize();
  }
}
