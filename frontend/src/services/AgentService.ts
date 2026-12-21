import type { Rpc } from "@/graphs/ApplicationGraph";
import { uploadFile } from "@/hooks/uploads";
import type { ObjectId } from "@/rpc/runtime";
import type { AgentDetail, WebhookAuth } from "@/rpc/types";

/// Agent writes: each sends its mutation, then refreshes the caches that show the agent.
export class AgentService {
  constructor(private readonly rpc: Rpc) {}

  /// Refreshes this agent, its project and the project list (project page and sidebar names).
  async rename(agent: AgentDetail, name: string): Promise<AgentDetail> {
    const updated = await this.rpc.agents.update.mutate({ id: agent.id, name });
    await Promise.all([
      this.rpc.agents.get.invalidate({ id: agent.id }),
      this.rpc.projects.get.invalidate({ id: agent.projectId }),
      this.rpc.projects.list.invalidate(),
    ]);
    return updated;
  }

  /// Deletes the agent with its runs and event history.
  async delete(agent: AgentDetail): Promise<void> {
    await this.rpc.agents.delete.mutate({ id: agent.id });
    await Promise.all([
      this.rpc.projects.list.invalidate(),
      this.rpc.projects.get.invalidate({ id: agent.projectId }),
      this.rpc.agents.get.invalidate({ id: agent.id }),
      this.rpc.runs.list.invalidate(),
      this.rpc.events.list.invalidate(),
    ]);
  }

  async setWebhookEnabled(agent: { id: ObjectId }, on: boolean): Promise<AgentDetail> {
    const updated = await this.rpc.agents.setWebhookEnabled.mutate({ id: agent.id, on });
    await this.rpc.agents.get.invalidate({ id: agent.id });
    return updated;
  }

  async setWebhookAuth(agent: AgentDetail, auth: WebhookAuth): Promise<AgentDetail> {
    const updated = await this.rpc.agents.setWebhookAuth.mutate({ id: agent.id, auth });
    await this.rpc.agents.get.invalidate({ id: agent.id });
    return updated;
  }

  /// Uploads the file, then attaches it as a context file. A failed attach orphans the upload; the sweep deletes it.
  async attachFile(id: ObjectId, file: File): Promise<void> {
    const uploadId = await uploadFile(file);
    await this.rpc.agents.attachFiles.mutate({ id, files: [{ uploadId, label: file.name }] });
    await this.rpc.agents.get.invalidate({ id });
  }

  async detachFile(id: ObjectId, uploadId: ObjectId): Promise<void> {
    await this.rpc.agents.detachFile.mutate({ id, uploadId });
    await this.rpc.agents.get.invalidate({ id });
  }
}
