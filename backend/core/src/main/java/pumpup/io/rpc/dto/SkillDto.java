package pumpup.io.rpc.dto;

import module java.base;

import jakarta.validation.constraints.NotBlank;

import pumpup.core.skill.SkillService.CuratedSkill;
import pumpup.domain.integration.SkillTypes.CustomSkill;

/// DTOs for the `skills.*` procedures — the org's skills library on the settings page and the new-project cards.
public final class SkillDto {
  private SkillDto() {
  }

  /// Output of `skills.list`: every catalog entry with whether the org has it on, then the custom skills.
  public record SkillListResult(List<CuratedSkill> curated, List<CustomSkill> custom) {
  }

  /// Input for `skills.setEnabled`: a catalog key.
  public record SetSkillEnabledInput(@NotBlank String key, boolean enabled) {
  }

  /// Input for `skills.addCustom`: a GitHub repo URL and the skill's folder or frontmatter name.
  public record AddCustomSkillInput(@NotBlank String url, @NotBlank String name) {
  }

  /// Input for `skills.removeCustom`: a custom skill's key.
  public record RemoveCustomSkillInput(@NotBlank String key) {
  }
}
