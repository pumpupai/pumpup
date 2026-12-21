package pumpup.domain.integration;

import module java.base;

/// The skills library's stored types: the org's choices in `TenantProps`, and where a skill lives.
public final class SkillTypes {
  private SkillTypes() {
  }

  /// A skill folder in a public GitHub repo, read at its default branch.
  ///
  /// @param path The folder holding `SKILL.md`, relative to the repo root; empty for the root.
  public record GitHubLocation(String owner, String repo, String path) {

    /// The skill folder's name; a skill at the repo root takes the repo's.
    public String folderName() {
      return path.isEmpty() ? repo : path.substring(path.lastIndexOf('/') + 1);
    }
  }

  /// A skill an admin added, by its key (the folder name) and location.
  public record CustomSkill(String key, GitHubLocation location) {
  }

  /// The org's skills library choices.
  ///
  /// @param choices Catalog key to the admin's on or off; a key not here has its catalog default.
  /// @param custom Skills an admin added, oldest first.
  public record SkillSettings(Map<String, Boolean> choices, List<CustomSkill> custom) {

    /// No choices yet.
    public static SkillSettings empty() {
      return new SkillSettings(Map.of(), List.of());
    }
  }
}
