import type { MantineColor } from "@mantine/core";
import * as R from "remeda";
import { useRoute } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { mkImproveRequest, useOpenChatWith } from "@/hooks/useOpenChatWith";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import { type ObjectId, objectId } from "@/rpc/runtime";
import type { AgentRow, Status } from "@/rpc/types";
import { relative } from "@/ui/common/time";
import { sessionTime, sortSessions, statusColor, statusCounts, statusLabel } from "./sessionDisplay";
import { useAgentView } from "./useAgentView";

export type AgentTab = "overview" | "progress" | "instructions" | "settings";
const TABS: AgentTab[] = ["overview", "progress", "instructions", "settings"];

/// How many runs the Overview lists — the rest are on Progress.
const RECENT_RUNS = 5;

/// The Overview's count tiles, in order — each opens Progress.
const COUNT_TILES: { status: Status; label: string }[] = [
  { status: "RUNNING", label: "Running runs" },
  { status: "WAITING", label: "Waiting runs" },
  { status: "DONE", label: "Finished runs" },
  { status: "ERROR", label: "Run errors" },
  { status: "CANCELLED", label: "Stopped runs" },
];

export type CountTile = { label: string; value: number; href: string };
/// One recent run — its name, when it last moved, and its status as a tag and a dot colour.
export type RecentRunRow = {
  id: ObjectId;
  name: string;
  when: string;
  status: string;
  color: MantineColor;
  href: string;
};
export type AgentDetailVM = ReturnType<typeof useAgentDetailViewModel>;

/// An agent's page: the tab from the path (Overview, Progress, Instructions, Settings; anything else is null,
/// a not-found), the agent and its project for the header, and the Overview's run counts and recent runs.
export function useAgentDetailViewModel(rpc: Rpc, chatComposer: ChatComposer, projectId: string, agentId: string) {
  const [, params] = useRoute("/projects/:projectId/agents/:agentId/:tab?");
  const tab = params?.tab === undefined ? "overview" : (TABS.find((t) => t === params.tab) ?? null);
  // Board or List — the Progress tab's switch sits in the tabs row, so the page owns it.
  const { view, setView } = useAgentView(agentId);
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const isOwner = useIsProjectOwner(rpc, objectId(projectId));
  const agentQuery = rpc.agents.get.useQuery({ id: objectId(agentId) });
  const chat = useOpenChatWith(rpc, chatComposer, objectId(projectId));
  const runsQuery = rpc.runs.list.useQuery({
    projectId: null,
    agentId: objectId(agentId),
    status: null,
    parentRunId: null,
  });

  const runs = sortSessions(runsQuery.data?.items ?? []);
  const counts = statusCounts(runs);
  const tabHrefs: Record<AgentTab, string> = {
    overview: routes.agent(projectId, agentId),
    progress: routes.agentProgress(projectId, agentId),
    instructions: routes.agentInstructions(projectId, agentId),
    settings: routes.agentSettings(projectId, agentId),
  };

  const agent = agentQuery.data ?? null;

  return {
    tab,
    tabHrefs,
    view,
    setView,
    project: projectQuery.data ?? null,
    isOwner,
    agent,
    /// The owner's "Improve in Chat"; a member has no chat.
    canChat: chat.canChat,
    /// Opens the project's chat with a request to improve the agent, its name linked.
    improveInChat: (a: AgentRow) => chat.openWith(mkImproveRequest(a.name, routes.agent(projectId, a.id))),
    loading: projectQuery.isPending || agentQuery.isPending,
    runsLoading: runsQuery.isPending,
    runsFailed: runsQuery.isError,
    counts: COUNT_TILES.map(
      (t): CountTile => ({
        label: t.label,
        value: counts[t.status],
        href: tabHrefs.progress,
      }),
    ),
    progressHref: tabHrefs.progress,
    crumbs: [
      { label: projectQuery.data?.name ?? "Project", href: routes.project(projectId) },
      // The agent pages are reached from the Agents page, so the trail goes through it.
      { label: "Agents", href: routes.projectPlaybook(projectId) },
      { label: agentQuery.data?.name ?? "Agent" },
    ],
    recentRuns: R.take(runs, RECENT_RUNS).map(
      (r): RecentRunRow => ({
        id: r.id,
        name: r.name,
        when: relative(sessionTime(r)),
        status: statusLabel(r.status),
        color: statusColor(r.status),
        href: routes.run(projectId, agentId, r.id),
      }),
    ),
  };
}
