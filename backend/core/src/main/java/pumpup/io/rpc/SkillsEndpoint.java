package pumpup.io.rpc;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.core.skill.SkillService;
import pumpup.common.auth.Role;
import pumpup.domain.integration.SkillTypes.CustomSkill;
import pumpup.infra.auth.RequiresRole;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.rpc.dto.SkillDto.AddCustomSkillInput;
import pumpup.io.rpc.dto.SkillDto.RemoveCustomSkillInput;
import pumpup.io.rpc.dto.SkillDto.SetSkillEnabledInput;
import pumpup.io.rpc.dto.SkillDto.SkillListResult;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `skills.*` — the org's skills library: the list any user reads, and the admin's changes to it.
@Service
@RpcEndpoint(prefix = "skills", surface = "spa")
@RequiredArgsConstructor
public class SkillsEndpoint implements RpcBean {

  private final SkillService skillService;

  /// `skills.list` — the catalog with the org's state, then its custom skills. Query, no role gate.
  @Query
  public SkillListResult list(Unit in) {
    var curated = skillService.listCurated();
    var custom = skillService.listCustom();
    return new SkillListResult(curated, custom);
  }

  /// `skills.setEnabled` — turns a catalog skill on or off for the org. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public Unit setEnabled(SetSkillEnabledInput in) {
    skillService.setCurated(in.key(), in.enabled());
    return new Unit();
  }

  /// `skills.addCustom` — adds a skill from a GitHub repo by its name; a 400 whose message the modal shows when it
  /// is declined. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public CustomSkill addCustom(AddCustomSkillInput in) {
    return skillService.addCustom(in.url(), in.name());
  }

  /// `skills.removeCustom` — removes a custom skill. Mutation, admin-gated.
  @Mutation
  @RequiresRole(Role.ADMIN)
  public Unit removeCustom(RemoveCustomSkillInput in) {
    skillService.removeCustom(in.key());
    return new Unit();
  }
}
