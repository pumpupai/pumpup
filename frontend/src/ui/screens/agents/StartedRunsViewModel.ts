import { useState } from "react";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import type { RunDetail } from "@/rpc/types";
import { sortByAttention, startedRunsSummary } from "./sessionDisplay";

/// How many started runs show before "Show all".
const SHOWN = 10;

export type StartedRunsVM = ReturnType<typeof useStartedRunsViewModel>;

/// The runs this run started (direct children only), attention first, each with its agent's face. The first
/// `SHOWN` rows show until the reader expands the list.
export function useStartedRunsViewModel(rpc: Rpc, run: RunDetail) {
  const [, navigate] = useLocation();
  const [showAll, setShowAll] = useState(false);
  const runsQuery = rpc.runs.list.useQuery({ projectId: null, agentId: null, status: null, parentRunId: run.id });
  // A cache hit — the run screen fetches the same key.
  const projectQuery = rpc.projects.get.useQuery({ id: run.projectId });
  const agentById = R.indexBy(projectQuery.data?.agents ?? [], (a) => a.id);

  const runs = sortByAttention(runsQuery.data?.items ?? []);
  const shown = showAll ? runs : R.take(runs, SHOWN);
  return {
    count: runs.length,
    title: `Started runs · ${runs.length}`,
    summary: startedRunsSummary(runs, run.join),
    rows: shown.map((r) => ({
      session: r,
      agent: agentById[r.agentId],
      showStatus: true,
      viewing: false,
      onView: () => navigate(routes.run(run.projectId, r.agentId, r.id)),
    })),
    showAllLabel: !showAll && runs.length > SHOWN ? `Show all ${runs.length}` : null,
    showAll: () => setShowAll(true),
  };
}
