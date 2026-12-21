import dayjs from "dayjs";
import pluralize from "pluralize";
import { useObserver } from "react-obsidian";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useOpenChatWith } from "@/hooks/useOpenChatWith";
import { useUnreadNotificationsCount } from "@/hooks/useUnreadNotificationsCount";
import type { ChatComposer } from "@/models/ChatComposer";
import type { ChatTurns } from "@/models/ChatTurns";
import { routes } from "@/routes";
import { objectId } from "@/rpc/runtime";
import type { AgentRow, RunRow } from "@/rpc/types";
import { clayColour, clayMantineColour } from "@/ui/common/clay";
import { approxIn, relative } from "@/ui/common/time";

/// How many runs Working on lists; the rest are counted.
const LIST = 5;
/// How many of the pane's links are the phone's bottom-bar tabs; the rest go in More.
const PHONE_TABS = 5;

/// One link to a project page; `kind` picks its icon in the view.
export type NavKind =
  | "chat"
  | "inbox"
  | "playbook"
  | "results"
  | "tables"
  | "forms"
  | "triggers"
  | "connections"
  | "settings";
export type NavItem = { kind: NavKind; label: string; href: string; active: boolean; badge: NavBadge };

/// What a link shows beside its name: a count that calls to act, a dot for something new with no count, a plain total
/// with no call to act, or nothing.
export type NavBadge = { type: "count"; n: number } | { type: "dot" } | { type: "total"; n: number } | null;

/// One run in Working on: its name, when it started, and its page.
export type PaneRun = { id: string; name: string; when: string; href: string };

export type ProjectPaneVM = ReturnType<typeof useProjectPaneViewModel>;

/// The project's pages beside its chat: the desktop's right pane, and the phone's bottom bar and More sheet. The pane
/// answers "is it working?" (a pulse line, failed runs to fix, the runs in progress); the Inbox link answers "what do I
/// need to do?". The runs stay live through the nudge stream's `runs.list` invalidations. The Inbox count is the project's
/// waiting runs plus its unread notes. Settings and Connections sit behind the gear.
export function useProjectPaneViewModel(
  rpc: Rpc,
  assistantChat: ChatTurns,
  chatComposer: ChatComposer,
  projectId: string,
) {
  const [location] = useLocation();
  const id = objectId(projectId);
  const projectQuery = rpc.projects.get.useQuery({ id });
  const runsQuery = rpc.runs.list.useQuery({ projectId: id, agentId: null, status: null, parentRunId: null });
  const unread = useUnreadNotificationsCount();
  const [unreadChats] = useObserver(assistantChat.unread);
  const chat = useOpenChatWith(rpc, chatComposer, id);

  const project = projectQuery.data ?? null;
  const runs = runsQuery.data?.items ?? [];
  const waiting = runs.filter((r) => r.status === "WAITING").length;
  const running = runs.filter((r) => r.status === "RUNNING");
  const failedToday = mkUnansweredFailures(runs);

  function link(kind: NavKind, label: string, href: string, active = location === href, badge: NavBadge = null) {
    return { kind, label, href, active, badge };
  }

  const links: NavItem[] = [
    // A dot once a reply lands while it is closed.
    link("chat", "Assistant", routes.project(projectId), undefined, unreadChats.has(id) ? { type: "dot" } : null),
    // Stays lit on its Notifications tab.
    link(
      "inbox",
      "Inbox",
      routes.projectInbox(projectId),
      location.startsWith(routes.projectInbox(projectId)),
      mkCount(waiting + unread),
    ),
    // What the project does, on its own page.
    link("playbook", "Agents", routes.projectPlaybook(projectId)),
    link("results", "Results", routes.projectResults(projectId)),
    // Its total is the project's tables.
    link(
      "tables",
      "Tables",
      routes.projectTables(projectId),
      undefined,
      project ? { type: "total", n: project.tables.length } : null,
    ),
    // Lit on a form's fill page too.
    link("forms", "Forms", routes.projectForms(projectId), location.startsWith(routes.projectForms(projectId))),
    link("triggers", "Triggers", routes.projectTriggers(projectId)),
  ];
  const phoneTabs = links.slice(0, PHONE_TABS);
  // Behind the gear on a desktop; in the More sheet on a phone.
  const gear: NavItem[] = [
    link("settings", "Settings", routes.projectSettings(projectId)),
    link("connections", "Connections", routes.projectConnections(projectId)),
  ];

  return {
    /// The open page's link in the project's own colour, so it reads clearly on its background: the darker tone taken
    /// further down in light, the colour lifted towards white in dark.
    projectColour: `light-dark(color-mix(in oklab, ${clayColour(projectId).to} 65%, black), color-mix(in oklab, ${clayColour(projectId).from} 55%, white))`,
    /// The Mantine colour of the project's icon tile.
    projectTileColour: clayMantineColour(projectId),
    /// The project's icon, beside its name; "" while it loads.
    projectIcon: project?.icon ?? "",
    /// The project's name; "" while it loads.
    projectName: project?.name ?? "",
    /// Is it alive: "Last run 12 minutes ago · Next May 21, 9am"; "No runs yet" before the first.
    pulse: runsQuery.isPending ? "" : mkPulse(runs, project?.agents ?? []),
    /// "5 runs failed today", the one row under Suggested fixes; null when none did, and then the section hides.
    failed: failedToday.length > 0 ? `${pluralize("run", failedToday.length, true)} failed today` : null,
    /// The owner's click on it: the chat opens with the request in its box, to send as is or add to; the Assistant
    /// finds the runs itself. Null for a member, who has no chat and sees the row as plain text.
    fixFailed: chat.canChat ? () => chat.openWith("Some runs failed today. Find out why and fix my agents.") : null,
    /// The runs in progress, newest first; empty shows "Nothing running".
    workingOn: mkRuns(projectId, running),
    workingOnMore: running.length > LIST ? pluralize("more run", running.length - LIST, true) : null,
    /// The pane's links: Assistant, Inbox, Agents, Results, Tables, Forms and Triggers.
    links,
    /// The gear's menu beside the project's name: Settings and Connections.
    gear,
    /// The phone's bottom bar: the first of the links, Assistant to Tables.
    phoneTabs,
    /// The phone's More sheet: the other links, then the gear's.
    phoneMore: [...links.slice(PHONE_TABS), ...gear],
    /// More is lit on any page the bottom bar's own tabs don't cover.
    moreActive: !phoneTabs.some((l) => l.active),
  };
}

/// A count badge, or none at zero.
function mkCount(n: number): NavBadge {
  return n > 0 ? { type: "count", n } : null;
}

/// Today's failures that are still unanswered: newer than their agent's latest finished run, so a run that succeeds
/// after a fix clears them. `RunRow` has no finish time, so runs go by when they started.
function mkUnansweredFailures(runs: RunRow[]): RunRow[] {
  const lastDoneByAgent = R.pipe(
    runs,
    R.filter((r) => r.status === "DONE"),
    R.groupBy((r) => r.agentId),
    R.mapValues((done) => Math.max(...done.map(startedAt))),
  );
  return runs.filter(
    (r) =>
      r.status === "ERROR" &&
      dayjs(startedAt(r)).isSame(dayjs(), "day") &&
      startedAt(r) > (lastDoneByAgent[r.agentId] ?? 0),
  );
}

/// When it last ran and when a schedule fires next — whichever apply.
function mkPulse(runs: RunRow[], agents: AgentRow[]): string {
  if (runs.length === 0) {
    return "No runs yet";
  }
  const last = R.firstBy(runs, [startedAt, "desc"]);
  const next = R.firstBy(
    agents.flatMap((a) => (a.schedule?.enabled && a.schedule.nextFireAt ? [a.schedule] : [])),
    (s) => s.nextFireAt?.epochMilliseconds ?? 0,
  );
  return joinParts([
    last?.createdAt ? `Last run ${relative(last.createdAt)}` : null,
    next?.nextFireAt ? `Next ${approxIn(next.nextFireAt.toString(), next.zone)}` : null,
  ]);
}

/// The newest `LIST` of `runs`, each with when it started and its run page.
function mkRuns(projectId: string, runs: RunRow[]): PaneRun[] {
  return R.pipe(
    runs,
    R.sortBy([startedAt, "desc"]),
    R.take(LIST),
    R.map((r) => ({
      id: r.id,
      name: r.name,
      when: `Started ${relative(r.createdAt)}`,
      href: routes.run(projectId, r.agentId, r.id),
    })),
  );
}

function joinParts(parts: (string | null)[]): string {
  return parts.filter(R.isTruthy).join(" · ");
}

/// When a run started, as epoch millis; 0 when unknown.
function startedAt(run: RunRow): number {
  return run.createdAt?.epochMilliseconds ?? 0;
}
