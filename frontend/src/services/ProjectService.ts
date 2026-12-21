import type { Rpc } from "@/graphs/ApplicationGraph";
import { createWithFreeName } from "@/hooks/freeProjectName";
import { uploadFile } from "@/hooks/uploads";
import type { ObjectId } from "@/rpc/runtime";
import type { FormRow, ProjectDetail, ProjectRow } from "@/rpc/types";

/// Project writes: each sends its mutation, then refreshes the caches that show the project.
export class ProjectService {
  constructor(private readonly rpc: Rpc) {}

  /// Creates the project under `name`, or under `name` plus the time when that name is taken.
  async create(name: string): Promise<ProjectRow> {
    const project = await createWithFreeName(name, (n) => this.rpc.projects.create.mutate({ name: n }));
    await this.rpc.projects.list.invalidate();
    return project;
  }

  async rename(id: ObjectId, name: string): Promise<ProjectDetail> {
    const updated = await this.rpc.projects.update.mutate({ id, name, icon: null });
    await Promise.all([this.rpc.projects.get.invalidate({ id }), this.rpc.projects.list.invalidate()]);
    return updated;
  }

  /// Deletes the project with its agents, runs and event history.
  async delete(id: ObjectId): Promise<void> {
    await this.rpc.projects.delete.mutate({ id });
    await Promise.all([
      this.rpc.projects.list.invalidate(),
      this.rpc.runs.list.invalidate(),
      this.rpc.events.list.invalidate(),
    ]);
  }

  /// Makes the current user an owner (admin only).
  async takeOver(id: ObjectId): Promise<ProjectDetail> {
    const project = await this.rpc.projects.takeOver.mutate({ id });
    await Promise.all([this.rpc.projects.listAll.invalidate(), this.rpc.projects.list.invalidate()]);
    return project;
  }

  async setMembers(id: ObjectId, members: ObjectId[]): Promise<ProjectDetail> {
    const project = await this.rpc.projects.updateMembers.mutate({ id, members });
    await this.doRefreshPeople(id);
    return project;
  }

  async setOwners(id: ObjectId, owners: ObjectId[]): Promise<ProjectDetail> {
    const project = await this.rpc.projects.updateOwners.mutate({ id, owners });
    await this.doRefreshPeople(id);
    return project;
  }

  private doRefreshPeople(id: ObjectId): Promise<unknown> {
    return Promise.all([
      this.rpc.projects.get.invalidate({ id }),
      this.rpc.projects.list.invalidate(),
      this.rpc.projects.listMembers.invalidate({ id }),
    ]);
  }

  /// Gives the project's agents a workspace MCP connection's tools.
  async addConnection(id: ObjectId, connectionId: ObjectId): Promise<ProjectDetail> {
    const project = await this.rpc.projects.addConnection.mutate({ id, connectionId });
    await this.rpc.projects.get.invalidate({ id });
    return project;
  }

  async removeConnection(id: ObjectId, connectionId: ObjectId): Promise<ProjectDetail> {
    const project = await this.rpc.projects.removeConnection.mutate({ id, connectionId });
    await this.rpc.projects.get.invalidate({ id });
    return project;
  }

  /// Turns a form's public link on (a new link) or off (the link stops working).
  async setFormPublic(projectId: ObjectId, formId: ObjectId, publicLink: boolean): Promise<FormRow> {
    const form = await this.rpc.projects.setFormPublic.mutate({ formId, publicLink });
    await this.rpc.projects.get.invalidate({ id: projectId });
    return form;
  }

  /// Uploads the file, then attaches it as a context file. A failed attach orphans the upload; the sweep deletes it.
  async attachFile(id: ObjectId, file: File): Promise<void> {
    const uploadId = await uploadFile(file);
    await this.rpc.projects.attachFiles.mutate({ id, files: [{ uploadId, label: file.name }] });
    await this.rpc.projects.get.invalidate({ id });
  }

  async detachFile(id: ObjectId, uploadId: ObjectId): Promise<void> {
    await this.rpc.projects.detachFile.mutate({ id, uploadId });
    await this.rpc.projects.get.invalidate({ id });
  }
}
