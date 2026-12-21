import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import { relative } from "@/ui/common/time";
import { useSessionViewModel } from "@/ui/screens/agents/SessionViewModel";
import { eventTone, statusColor } from "@/ui/screens/agents/sessionDisplay";

export type RequestPanelVM = ReturnType<typeof useRequestPanelViewModel>;

/// The Inbox's request detail: the run's own view model, plus the header's display data.
export function useRequestPanelViewModel(rpc: Rpc, chatComposer: ChatComposer, runId: string) {
  const session = useSessionViewModel(rpc, chatComposer, runId);
  const { detail, openRequest } = session;
  return {
    session,
    title: detail?.name ?? " ",
    /// The open request's line under the title; null with none open.
    request: openRequest && {
      /// Orange while it waits on someone, else grey.
      dotColor: session.openRequestLive && !session.answerTag ? statusColor("WAITING") : "gray",
      kindLabel: eventTone(openRequest.payload),
      time: relative(openRequest.requestedAt.toString()),
    },
    /// The run's own page; null until the run loads.
    runPath: detail && routes.run(detail.projectId, detail.agentId, detail.id),
    /// The owner's "Discuss with Assistant"; null for a member, or until the run loads.
    discuss: detail && session.canChat ? () => session.discussInChat(detail) : null,
  };
}
