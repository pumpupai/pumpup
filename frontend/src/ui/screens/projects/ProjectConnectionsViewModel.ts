import type { Rpc } from "@/graphs/ApplicationGraph";
import { objectId } from "@/rpc/runtime";

export type ProjectConnectionsVM = ReturnType<typeof useProjectConnectionsViewModel>;

/// The project's Connections page: the project its two sections render.
export function useProjectConnectionsViewModel(rpc: Rpc, projectId: string) {
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  return { project: projectQuery.data ?? null, loading: projectQuery.isPending };
}
