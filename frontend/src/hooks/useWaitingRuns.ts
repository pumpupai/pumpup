import type { Rpc } from "@/graphs/ApplicationGraph";
import type { RunRow } from "@/rpc/types";

/// Every run in the workspace waiting on a person: one tenancy-wide query, shared by the shell's tab title and the
/// rail's per-project badges.
export function useWaitingRuns(rpc: Rpc): RunRow[] {
  return (
    rpc.runs.list.useQuery({ projectId: null, agentId: null, status: "WAITING", parentRunId: null }).data?.items ?? []
  );
}
