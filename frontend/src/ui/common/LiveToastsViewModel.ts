import type { Rpc } from "@/graphs/ApplicationGraph";

export type LiveToastsVM = ReturnType<typeof useLiveToastsViewModel>;

/// The user's projects, which let a toast through outside a project; undefined while they load.
export function useLiveToastsViewModel(rpc: Rpc) {
  const projects = rpc.projects.list.useQuery({}).data?.items;
  return { projects };
}
