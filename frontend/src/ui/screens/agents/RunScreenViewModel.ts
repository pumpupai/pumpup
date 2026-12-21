import { useEffect } from "react";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import { objectId } from "@/rpc/runtime";

export type RunScreenVM = ReturnType<typeof useRunScreenViewModel>;

/// A run's full page: the breadcrumb (its project) over the run detail; the agent pages stay out of the trail. The path is
/// the run's real project and agent — a link whose ids don't match the run is rewritten to the run's own path.
export function useRunScreenViewModel(rpc: Rpc, projectId: string, agentId: string, runId: string) {
  const [, navigate] = useLocation();
  const runQuery = rpc.runs.get.useQuery({ id: objectId(runId) });
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const run = runQuery.data;
  const misplaced = run != null && (run.projectId !== projectId || run.agentId !== agentId);

  // biome-ignore lint/correctness/useExhaustiveDependencies: fires once per mismatch; the redirect replaces this page.
  useEffect(() => {
    if (misplaced && run) {
      navigate(routes.run(run.projectId, run.agentId, run.id), { replace: true });
    }
  }, [misplaced]);

  return {
    crumbs: [
      { label: projectQuery.data?.name ?? "Project", href: routes.project(projectId) },
      { label: run?.name ?? "Run" },
    ],
  };
}
