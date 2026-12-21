import { useDocumentTitle } from "@mantine/hooks";
import * as badgin from "badgin";
import { useEffect } from "react";
import { useObserver } from "react-obsidian";
import { useRoute } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useUrlProjectId } from "@/hooks/useUrlProjectId";
import { useWaitingRuns } from "@/hooks/useWaitingRuns";
import type { ChatComposer } from "@/models/ChatComposer";

export type AppShellVM = ReturnType<typeof useAppShellViewModel>;

/// The shell's frame: on a desktop the project rail shows on every page; on a phone the header names the project and, inside
/// one, the bottom bar holds its pages. The workspace's waiting total drives the tab title and app badge on every page.
/// While the chat's message box has focus, the phone's bottom bar steps aside for the keyboard.
export function useAppShellViewModel(rpc: Rpc, chatComposer: ChatComposer) {
  const [onInbox] = useRoute("/projects/:projectId/inbox/*?");
  const projectId = useUrlProjectId();
  const waiting = useWaitingRuns(rpc).length;
  const [typing] = useObserver(chatComposer.focused);

  useDocumentTitle(waiting > 0 ? `(${waiting}) Pump Up` : "Pump Up");
  // favicon badge in a tab, app-icon badge when installed (Firefox lacks it); 0 clears
  // badgin's native path only knows the removed experimental API, so we call setAppBadge ourselves
  useEffect(() => {
    badgin.set(waiting, { method: "Favicon" });
    navigator.setAppBadge?.(waiting);
  }, [waiting]);

  return {
    /// The project in the URL, or null on workspace pages — it scopes the notes feed.
    projectId,
    /// The Inbox sits on the side bars' own ground, its card floating there, with no borders between them.
    onGround: onInbox,
    /// The chat's message box has focus.
    typing,
  };
}
