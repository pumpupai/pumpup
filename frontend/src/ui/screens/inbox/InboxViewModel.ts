import { useMatches } from "@mantine/core";
import { useEffect } from "react";
import { useObserver } from "react-obsidian";
import * as R from "remeda";
import { useLocation } from "wouter";
import { parseObjectId } from "@/common/utils";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { usePush } from "@/hooks/usePush";
import { useUnreadNotificationsCount } from "@/hooks/useUnreadNotificationsCount";
import type { Inbox } from "@/models/Inbox";
import type { WebPush } from "@/platform/types";
import { routes, SESSION_PARAM } from "@/routes";
import { objectId } from "@/rpc/runtime";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { sortSessions } from "@/ui/screens/agents/sessionDisplay";

export type InboxTab = "requests" | "notifications";
const TABS: InboxTab[] = ["requests", "notifications"];

/// A project's Inbox action queue: every run of the project waiting on a person, across its agents, beside the selected
/// run's detail. One `runs.list` pinned to WAITING; selection lives in `?session=`. `tab` is the path's segment
/// (none is Requests; anything but Requests or Notifications is null, a not-found).
export function useInboxViewModel(
  rpc: Rpc,
  webPush: WebPush,
  inbox: Inbox,
  projectId: string,
  tabParam: string | undefined,
) {
  const tab = tabParam === undefined ? "requests" : (TABS.find((t) => t === tabParam) ?? null);
  const [, navigate] = useLocation();
  const unread = useUnreadNotificationsCount();
  const { get, set } = useQueryFilters();
  const push = usePush(webPush);
  // Under `sm` the Inbox is Focus, one request at a time; above it the Reader, the queue beside the open request.
  const mobile = useMatches({ base: true, sm: false });
  const runsQuery = rpc.runs.list.useQuery({
    projectId: objectId(projectId),
    agentId: null,
    status: "WAITING",
    parentRunId: null,
  });

  const waiting = sortSessions(runsQuery.data?.items ?? []);
  const ids = R.map(waiting, R.prop("id"));
  // A well-formed `?session=` is the selection, in the queue or not (a deep link, or a run answered elsewhere, still
  // shows). parseObjectId guards against a hand-edited junk id.
  const viewingId = parseObjectId(get(SESSION_PARAM));
  const index = viewingId ? ids.indexOf(viewingId) : -1;

  /// Selects the row `delta` from the open one; off-list (nothing open, or a run gone from the queue) enters at top.
  function step(delta: number) {
    if (ids.length === 0) {
      return;
    }
    const nextIndex = index === -1 ? 0 : R.clamp(index + delta, { min: 0, max: ids.length - 1 });
    set({ [SESSION_PARAM]: ids[nextIndex] });
  }

  // With nothing selected the first row opens, written to the URL so a newer waiting run can't slide in under it.
  const first = ids[0] ?? null;
  // biome-ignore lint/correctness/useExhaustiveDependencies: `set` is a fresh closure every render.
  useEffect(() => {
    if (tab === "requests" && viewingId === null && first !== null) {
      set({ [SESSION_PARAM]: first });
    }
  }, [tab, viewingId, first]);

  // A queue: once the open request is answered here, the next one opens, as Next would; the answered row drops
  // out on the refetch. A request someone else resolved stays on screen with who answered it.
  const [lastAnswered] = useObserver(inbox.answeredHere);
  // biome-ignore lint/correctness/useExhaustiveDependencies: fires once per answer; `step` reads the queue then.
  useEffect(() => {
    if (lastAnswered !== null && lastAnswered === viewingId) {
      step(1);
    }
  }, [lastAnswered]);

  const rows = R.map(waiting, (s) => ({
    session: s,
    viewing: s.id === viewingId,
    onView: () => set({ [SESSION_PARAM]: s.id }),
  }));

  const tabHrefs: Record<InboxTab, string> = {
    requests: routes.projectInbox(projectId),
    notifications: routes.projectInboxNotifications(projectId),
  };

  /// The tab control's choice; takes the control's raw value, so no cast at the call site.
  function changeTab(value: string | null) {
    const next = TABS.find((t) => t === value);
    if (next) {
      navigate(tabHrefs[next]);
    }
  }

  return {
    tab,
    changeTab,
    /// The Requests tab's badge: waiting requests; null hides it.
    waitingLabel: waiting.length > 0 ? String(waiting.length) : null,
    /// The Notifications tab's badge; null hides it.
    unreadLabel: unread > 0 ? String(unread) : null,
    /// Beside the tabs, push on this device as a bell button; hidden where the browser blocks or lacks it.
    pushShown: push.status !== "denied" && push.status !== "unsupported",
    pushOn: push.status === "on",
    /// The bell's tooltip: what a click does.
    pushTooltip: push.status === "on" ? "Turn off push notifications" : "Turn on push notifications",
    pushBusy: push.busy,
    /// The bell's click: turns push on (on iOS outside the Home Screen app, opens the install steps) or off.
    togglePush: () => (push.status === "on" ? push.disable() : push.enable()),
    /// The list's note in place of rows: loading, or nothing waiting; null shows the rows.
    listNote: runsQuery.isPending ? "Loading…" : rows.length === 0 ? "No requests waiting." : null,
    loading: runsQuery.isPending,
    // The queue itself failed to load — say so with a retry, rather than an endless loader or "no requests".
    loadFailed: runsQuery.isError,
    reload: () => runsQuery.refetch(),
    /// A phone shows Focus, one request at a time; a computer the Reader.
    focus: mobile,
    rows,
    viewingId,
    canPrev: index > 0,
    canNext: index >= 0 && index < ids.length - 1,
    selectNext: () => step(1),
    selectPrev: () => step(-1),
  };
}

export type InboxVM = ReturnType<typeof useInboxViewModel>;
