import { keepPreviousData } from "@tanstack/react-query";
import * as R from "remeda";
import { parseObjectId } from "@/common/utils";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import { objectId } from "@/rpc/runtime";
import type { ResultRow } from "@/rpc/types";
import { dayStartInstant, parsePage, useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { absolute } from "@/ui/common/time";
import type { ResolvedAttachment } from "@/ui/screens/agents/Attachments";

/// One publish: who published it, from which run and when, and its files as attachment cards.
export type ResultGroup = {
  key: string;
  agentName: string;
  runName: string;
  runHref: string;
  when: string;
  files: ResolvedAttachment[];
};
export type ResultsVM = ReturnType<typeof useResultsViewModel>;

/// Matches the backend's page size: the pager counts publishes.
const PAGE_SIZE = 20;

/// The project's Results page: the files its agents published, newest publish first, filtered by agent (`?agent=`) and
/// date range (`?from=`, `?to=`), paged (`?page=`). A publish is a run event, so the run nudge refetches it.
export function useResultsViewModel(rpc: Rpc, projectId: string) {
  const id = objectId(projectId);
  const { get, set } = useQueryFilters();
  const from = get("from");
  const to = get("to");
  const page = parsePage(get("page"));
  const projectQuery = rpc.projects.get.useQuery({ id });
  const resultsQuery = rpc.projects.results.useQuery(
    {
      projectId: id,
      agentId: parseObjectId(get("agent")),
      from: dayStartInstant(from, 0),
      to: dayStartInstant(to, 1),
      page: page - 1,
    },
    { placeholderData: keepPreviousData },
  );

  const groups = mkGroups(projectId, resultsQuery.data?.items ?? []);
  const total = resultsQuery.data?.total ?? 0;
  return {
    project: projectQuery.data ?? null,
    loading: projectQuery.isPending,
    agentOptions: (projectQuery.data?.agents ?? []).map((a) => ({ value: a.id as string, label: a.name })),
    agent: get("agent") || null,
    dateRange: [from || null, to || null] as [string | null, string | null],
    groups,
    empty: groups.length === 0 && !resultsQuery.isFetching && !resultsQuery.error,
    /// The empty card's words: whether a filter hides results, or there are none yet.
    emptyText:
      get("agent") || from || to
        ? "No results match these filters."
        : "No results yet. An agent publishes here the files a person will want to browse later.",
    page,
    pageCount: Math.ceil(total / PAGE_SIZE),
    error: resultsQuery.error?.message ?? null,
    setAgent: (v: string | null) => set({ agent: v, page: null }),
    setDateRange: ([f, t]: [string | null, string | null]) => set({ from: f, to: t, page: null }),
    setPage: (p: number) => set({ page: p === 1 ? null : String(p) }),
  };
}

/// The rows of one publish share its run and time; the rows come newest publish first, so grouping keeps that order.
function mkGroups(projectId: string, rows: ResultRow[]): ResultGroup[] {
  return R.pipe(
    rows,
    R.groupBy((r) => `${r.runId}:${r.publishedAt.toString()}`),
    R.entries(),
    R.map(([key, group]) => {
      const first = group[0];
      return {
        key,
        agentName: first.agentName,
        runName: first.runName,
        runHref: routes.run(projectId, first.agentId, first.runId),
        when: absolute(first.publishedAt.toString()),
        files: group.map((r) => ({ ...r.file, label: r.label })),
      };
    }),
  );
}
