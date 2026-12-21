import type { Rpc } from "@/graphs/ApplicationGraph";
import type { AddCustomSkillInput, CustomSkill, SetSkillEnabledInput } from "@/rpc/types";

/// The org's skills library writes; each one refreshes the skill list.
export class SkillService {
  constructor(private readonly rpc: Rpc) {}

  async setEnabled(input: SetSkillEnabledInput): Promise<void> {
    await this.rpc.skills.setEnabled.mutate(input);
    await this.refreshList();
  }

  async addCustom(input: AddCustomSkillInput): Promise<CustomSkill> {
    const skill = await this.rpc.skills.addCustom.mutate(input);
    await this.refreshList();
    return skill;
  }

  async removeCustom(key: string): Promise<void> {
    await this.rpc.skills.removeCustom.mutate({ key });
    await this.refreshList();
  }

  private async refreshList(): Promise<void> {
    await this.rpc.skills.list.invalidate();
  }
}
