import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { routes, STEP_PARAM } from "@/routes";
import { objectId } from "@/rpc/runtime";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { sortSessions, stepColumns } from "./sessionDisplay";

export type AgentSessionsVM = ReturnType<typeof useAgentSessionsViewModel>;

/// The agent's Progress tab — Board + List over its sessions. Rows are `runs.list` (BE-derived status
/// + step + waiting clock); both views group sessions by their current step — one column per declared
/// step, in flow order, terminal steps included (so closed/done sessions stay visible in their step).
/// A card/row opens the run's page.
export function useAgentSessionsViewModel(rpc: Rpc, projectId: string, agentId: string) {
  const pid = objectId(agentId);
  const [, navigate] = useLocation();
  const { get } = useQueryFilters();
  const agentQuery = rpc.agents.get.useQuery({ id: pid });
  const runsQuery = rpc.runs.list.useQuery({ projectId: null, agentId: pid, status: null, parentRunId: null });

  const sessions = sortSessions(runsQuery.data?.items ?? []);
  const loading = agentQuery.isPending || runsQuery.isPending;
  // The column the URL asks for (`?step=`, from an Agents page step tag) is scrolled into view and marked.
  const focusStepId = get(STEP_PARAM) || null;
  const columns = stepColumns(agentQuery.data?.steps.steps ?? [], sessions).map((col) => ({
    ...col,
    focused: col.id === focusStepId,
  }));

  return {
    agent: agentQuery.data,
    loading,
    columns,
    focusStepId,
    openSession: (sessionId: string) => navigate(routes.run(projectId, agentId, sessionId)),
  };
}
