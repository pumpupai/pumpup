import { rpc } from "@/rpc/client";
import type { Nudge } from "@/rpc/types";
import { liveConnected, queryClient, toastNudge } from "./index";

/// Invalidations owed by the nudges of the current tick, keyed per query, flushed on the next microtask —
/// a server batch lands as one refetch per query rather than one per nudge.
const pending = new Map<string, () => Promise<void>>();

/// Queue one invalidation; the first in a tick schedules the flush.
function invalidate(key: string, run: () => Promise<void>) {
  if (pending.size === 0) {
    queueMicrotask(flush);
  }
  pending.set(key, run);
}

function flush() {
  const runs = [...pending.values()];
  pending.clear();
  for (const run of runs) {
    void run();
  }
}

/// What each nudge means for the cache — every query that reads the moved thing — or a toast to show.
function onNudge(n: Nudge) {
  switch (n.type) {
    case "Run":
      invalidate(`runs.get:${n.runId}`, () => rpc.runs.get.invalidate({ id: n.runId }));
      invalidate("runs.list", () => rpc.runs.list.invalidate());
      invalidate("events.list", () => rpc.events.list.invalidate());
      invalidate("projects.results", () => rpc.projects.results.invalidate());
      invalidate("hitl.requestDetail", () => rpc.hitl.requestDetail.invalidate());
      break;
    case "Project":
      invalidate(`projects.get:${n.projectId}`, () => rpc.projects.get.invalidate({ id: n.projectId }));
      invalidate("projects.list", () => rpc.projects.list.invalidate());
      break;
    case "Assistant":
      invalidate(`assistant.history:${n.projectId}`, () =>
        rpc.assistant.history.invalidate({ projectId: n.projectId }),
      );
      break;
    case "Agent":
      invalidate(`agents.get:${n.agentId}`, () => rpc.agents.get.invalidate({ id: n.agentId }));
      invalidate("projects.get", () => rpc.projects.get.invalidate());
      invalidate("projects.list", () => rpc.projects.list.invalidate());
      break;
    case "McpConnections":
      invalidate("mcpConnections.list", () => rpc.mcpConnections.list.invalidate());
      break;
    case "Toast":
      toastNudge.value = n;
      break;
  }
}

/// The pause before reopening a cleanly closed stream.
const RECONNECT_MS = 1000;

/// Open the tenant's nudge stream for the tab's lifetime. Nudges missed while down are gone, so every
/// open after the first refetches everything.
export function startLive() {
  let opened = false;
  const open = () =>
    rpc.live.watch.subscribe(
      {},
      {
        onOpen: () => {
          liveConnected.value = true;
          if (opened) {
            void queryClient.invalidateQueries({ queryKey: ["rpc"] });
          }
          opened = true;
        },
        onEvent: onNudge,
        onError: () => {
          liveConnected.value = false;
        },
        // A clean server close (shutdown, LB hour cap) is final for fetch-event-source — reopen after a
        // beat, so a shutting-down server has stopped accepting; still down, the connect fails into the
        // backoff path above.
        onClose: () => {
          liveConnected.value = false;
          setTimeout(open, RECONNECT_MS);
        },
      },
    );
  open();
}
