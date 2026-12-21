import type { Rpc } from "@/graphs/ApplicationGraph";
import { backendConfig } from "@/infra/backend";
import type { ObjectId } from "@/rpc/runtime";

/// True when the current user is one of the project's owners; `false` while the project list loads.
/// Callers gate the owner-only controls (edit, delete, members) on it.
export function useIsProjectOwner(rpc: Rpc, projectId: ObjectId): boolean {
  const projects = rpc.projects.list.useQuery({}).data?.items ?? [];
  return projects.some((a) => a.id === projectId && isProjectOwner(a));
}

/// True when the current user is one of `project`'s owners.
export function isProjectOwner(project: { owners: ObjectId[] }): boolean {
  return project.owners.includes(backendConfig.systemInfo.userId);
}
