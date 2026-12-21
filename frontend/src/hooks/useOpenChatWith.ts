import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import type { ObjectId } from "@/rpc/runtime";

/// Opens the project's chat with `text` started in its box, for the owner to finish and send. `canChat` is false for a
/// member, as the chat is the owner's: callers hide their button then.
export function useOpenChatWith(rpc: Rpc, chatComposer: ChatComposer, projectId: ObjectId) {
  const [, navigate] = useLocation();
  const isOwner = useIsProjectOwner(rpc, projectId);

  function openWith(text: string) {
    chatComposer.draft.value = { projectId, text };
    navigate(routes.project(projectId));
  }

  return { canChat: isOwner, openWith };
}

/// The draft that asks the chat to improve one agent, its name linked so the chat can look the agent up.
export function mkImproveRequest(agentName: string, agentHref: string): string {
  return `Help me improve [${agentName}](${agentHref}): `;
}

/// The draft that asks the chat about one run, its name linked so the chat can look the run up.
export function mkRunQuestion(runName: string, runHref: string): string {
  return `I have a question about [${runName}](${runHref}): `;
}
