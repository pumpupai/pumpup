import { keepPreviousData } from "@tanstack/react-query";
import * as R from "remeda";
import { useLocation } from "wouter";
import { parseObjectId } from "@/common/utils";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import type { AgentRow, EventRow, ProjectRow } from "@/rpc/types";
import { dayStartInstant, parsePage, useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { timestamp } from "@/ui/common/time";

/// One table row — raw `EventRow` fields (payload stays off the table; its detail lives behind the
/// row click). Only `time`/`agentName` are formatted; every other column is the field verbatim.
export type LogRow = Pick<
  EventRow,
  "id" | "eventType" | "source" | "owner" | "transitionTo" | "runId" | "projectId" | "agentId"
> & {
  time: ReturnType<typeof timestamp>;
  agentName: AgentRow["name"];
};

const PAGE_SIZE = 50;

/// Tenancy-wide event log over `events.list` (fixed `_id` desc): URL-param filters, server-side
/// offset pagination (mantine-datatable owns the pager). Row click jumps to the owning run.
export function useLogViewerViewModel(rpc: Rpc) {
  const { get, set } = useQueryFilters();
  const [, navigate] = useLocation();

  // URL is the single source of filter state. (`types`/`source` filtering exists on the BE but
  // has no UI nor URL contract yet — it arrives with the codegen enum-values item, misc.md.)
  const projectIdText = get("projectId");
  const projectId = parseObjectId(projectIdText);
  const agentIdText = get("agentId");
  const agentId = parseObjectId(agentIdText);
  const runIdText = get("runId");
  const runId = parseObjectId(runIdText);
  const from = get("from");
  const to = get("to");
  // A typed-but-unparseable id matches no event — show zero rows (skip the fetch), never silently
  // drop the filter and show everything. (`objectId()` would white-screen.) Dates come from the
  // picker (always valid); a hand-edited junk date just falls through to "no date filter".
  const unmatchable =
    (projectIdText !== "" && projectId === null) ||
    (agentIdText !== "" && agentId === null) ||
    (runIdText !== "" && runId === null);
  const page = parsePage(get("page"));

  const eventsQuery = rpc.events.list.useQuery(
    {
      projectId: projectId,
      agentId,
      runId,
      types: [],
      source: null,
      from: dayStartInstant(from, 0),
      to: dayStartInstant(to, 1),
      page: page - 1,
      pageSize: PAGE_SIZE,
    },
    { placeholderData: keepPreviousData, enabled: !unmatchable },
  );
  const projectsQuery = rpc.projects.list.useQuery({});

  // A failed query keeps its previous data (keepPreviousData) — blank the table rather than render
  // stale rows under the error alert as if they matched the bad filter.
  const blank = unmatchable || eventsQuery.isError;
  const projects = projectsQuery.data?.items ?? [];
  const agentsById = R.pipe(
    projects,
    R.flatMap((project) => project.agents),
    R.indexBy((p) => p.id),
  );
  const items = blank ? [] : (eventsQuery.data?.items ?? []);
  const rows: LogRow[] = items.map((e) => ({
    id: e.id,
    eventType: e.eventType,
    time: timestamp(e.timestamp.toString()),
    agentName: agentsById[e.agentId]?.name ?? e.agentId,
    source: e.source,
    owner: e.owner,
    transitionTo: e.transitionTo,
    runId: e.runId,
    projectId: e.projectId,
    agentId: e.agentId,
  }));

  // Filter setters bundle `page: null` into the same set() — `set` snapshots the search string, so
  // a separate reset call in the same tick would clobber the filter change.
  return {
    rows,
    total: blank ? 0 : (eventsQuery.data?.total ?? 0),
    page,
    pageSize: PAGE_SIZE,
    setPage: (p: number) => set({ page: p === 1 ? null : String(p) }),
    fetching: eventsQuery.isFetching,
    error: eventsQuery.error?.message ?? null,
    filters: {
      projectId: projectIdText || null,
      agentId: agentIdText || null,
      dateRange: [from || null, to || null] as [string | null, string | null],
      runId: runIdText,
    },
    setProject: (v: string | null) => set({ projectId: v, page: null }),
    setAgent: (v: string | null) => set({ agentId: v, page: null }),
    setDateRange: ([f, t]: [string | null, string | null]) => set({ from: f, to: t, page: null }),
    setRunId: (v: string) => set({ runId: v || null, page: null }),
    projectOptions: projects.map((project) => ({ value: project.id as string, label: project.name })),
    agentOptions: projects.map(toOptionGroup),
    onRowClick: ({ record }: { record: LogRow }) =>
      navigate(routes.run(record.projectId, record.agentId, record.runId)),
  };
}

/// One filter option group per project, its agents inside.
function toOptionGroup(project: ProjectRow) {
  return {
    group: project.name,
    items: project.agents.map((p) => ({ value: p.id as string, label: p.name })),
  };
}
