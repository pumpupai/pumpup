package pumpup.domain.integration;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.bson.types.ObjectId;
import org.springframework.stereotype.Service;

import pumpup.domain.auth.AuthService;
import pumpup.domain.integration.SkillTypes.CustomSkill;
import pumpup.domain.integration.SkillTypes.SkillSettings;

/// The integration package (MCP connections, secrets, skill settings) for other domain packages; connecting and
/// disconnecting live in core's `McpConnectionService`, the skills library in core's `SkillService`.
@Service
@RequiredArgsConstructor
public class IntegrationService {

  private final McpConnectionRepository mcpConnectionRepository;
  private final AuthService authService;

  /// The connections of `ids`; tenant-scoped, so another tenant's id is as unknown as a made-up one.
  public List<McpConnection> findConnections(Set<ObjectId> ids) {
    return mcpConnectionRepository.findAllById(ids);
  }

  /* ---- skill settings ---- */

  /// The org's skills library choices.
  public SkillSettings findSkillSettings() {
    return authService.findTenantProps().skills();
  }

  /// Records the admin's choice for a catalog skill.
  public void setSkillChoice(String key, boolean enabled) {
    updateSkillSettings(s -> {
      var choices = new HashMap<>(s.choices());
      choices.put(key, enabled);
      return new SkillSettings(choices, s.custom());
    });
  }

  /// Adds a custom skill.
  public void addCustomSkill(CustomSkill skill) {
    updateSkillSettings(s -> {
      var custom = Stream.concat(s.custom().stream(), Stream.of(skill)).toList();
      return new SkillSettings(s.choices(), custom);
    });
  }

  /// Removes the custom skill `key`.
  public void removeCustomSkill(String key) {
    updateSkillSettings(s -> {
      var custom = s.custom().stream().filter(c -> !c.key().equals(key)).toList();
      return new SkillSettings(s.choices(), custom);
    });
  }

  /// Saves the org's skill settings with `change` applied.
  private void updateSkillSettings(UnaryOperator<SkillSettings> change) {
    var props = authService.findTenantProps();
    var skills = change.apply(props.skills());
    authService.updateTenantProps(props.withSkills(skills));
  }
}
