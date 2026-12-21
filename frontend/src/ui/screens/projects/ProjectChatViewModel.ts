import { isNotEmpty, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useObserver } from "react-obsidian";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { uploadFile } from "@/hooks/uploads";
import { backendConfig } from "@/infra/backend";
import type { ChatComposer } from "@/models/ChatComposer";
import { type ChatTurns, mkChatLines, mkChatRows } from "@/models/ChatTurns";
import { objectId } from "@/rpc/runtime";
import type { ChatHistory, ProjectDetail, Sent } from "@/rpc/types";
import type { ChatService } from "@/services/ChatService";
import { useStarters } from "@/ui/common/hooks/useStarters";

export type ProjectChatVM = ReturnType<typeof useProjectChatViewModel>;

/// The starter messages for a project that has agents.
const SUGGESTIONS = ["Suggest improvements to my agents", "Suggest new features", "Show me my recent runs"];

/// The project's chat page, shared by the project's members: the history with this tab's running turn after it, and the input
/// with its picked files.
export function useProjectChatViewModel(
  rpc: Rpc,
  assistantChat: ChatTurns,
  chatComposer: ChatComposer,
  chatService: ChatService,
  projectId: string,
) {
  const id = objectId(projectId);
  const projectQuery = rpc.projects.get.useQuery({ id });
  const historyQuery = rpc.assistant.history.useQuery({ projectId: id });
  const [running] = useObserver(assistantChat.running);
  const [unread] = useObserver(assistantChat.unread);
  // A message another page leaves for this project's chat: on opening it, or while it is already open (the pane's "Fix with
  // Assistant").
  const [draft] = useObserver(chatComposer.draft);
  // A draft in the box counts as typing, so a page opened with one starts without them.
  const starters = useStarters(SUGGESTIONS, (text) => assistantChat.send(id, text), draft?.projectId === projectId);
  const form = useForm<{ text: string }>({
    mode: "uncontrolled",
    initialValues: { text: "" },
    validate: { text: isNotEmpty() },
    onValuesChange: starters.hide,
  });
  const [files, setFiles] = useState<File[]>([]);
  const sendTurn = useMutation({
    mutationFn: doSend,
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  const stopTurn = useMutation({
    mutationFn: () => chatService.stop(id),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  const project = projectQuery.data ?? null;
  const turn = running.get(id);
  const busy = turn !== undefined || sendTurn.isPending;
  const lines = mkChatLines(historyQuery.data?.lines ?? [], turn?.lines ?? []);
  // only the sender stops a turn: the running turn's message is the last one sent
  const lastSent = R.findLast(lines, (line): line is Sent => line.type === "Sent");
  const canStop = turn !== undefined && lastSent?.author.userId === backendConfig.systemInfo.userId;
  // biome-ignore lint/correctness/useExhaustiveDependencies: attach when a fetched history shows a running turn
  useEffect(attachTurn, [historyQuery.data]);
  // A draft for this project goes in the box (which hides the suggestions, as typing does), then clears, so a later visit
  // opens empty.
  // biome-ignore lint/correctness/useExhaustiveDependencies: runs as each draft arrives; the form is the page's own
  useEffect(() => {
    if (draft?.projectId === projectId) {
      form.setFieldValue("text", draft.text);
      chatComposer.draft.value = null;
    }
  }, [draft]);
  // The open chat shows the reply, so the sidebar's dot never lights for it.
  // biome-ignore lint/correctness/useExhaustiveDependencies: re-run each time a reply marks a project unread
  useEffect(() => assistantChat.markRead(id), [unread, id]);

  /// A turn running on the server that this tab did not send (a reload, another device): follow it.
  function attachTurn() {
    const history = historyQuery.data;
    if (history?.runningTurnId) {
      assistantChat.attach(id, history.runningTurnId, mkLastSentText(history));
    }
  }

  /// Sends a starter as it is: the files picked in the box stay there for the user's own message.
  /// Uploads the picked files, then sends; the text and every file stay if an upload fails.
  async function doSend(v: { text: string }) {
    const attachments = await Promise.all(files.map(async (f) => ({ uploadId: await uploadFile(f), label: f.name })));
    assistantChat.send(id, v.text.trim(), attachments);
    starters.hide();
    form.reset();
    setFiles([]);
  }

  return {
    project,
    loading: projectQuery.isPending,
    rows: mkChatRows(historyQuery.data?.lines ?? [], turn?.lines ?? []),
    /// A turn runs on this project, or this tab is uploading its files: the server takes one turn per project at a time.
    busy,
    /// Starter messages over the message box; a click sends one.
    suggestions: starters.suggestions,
    /// The starters show: not for a project with no agents, once hidden, or while a turn runs.
    suggestionsOpen: showSuggestions(starters.hidden, busy, project),
    /// The tray's x: hides the starters until the page opens again.
    hideSuggestions: starters.hide,
    form,
    attach: {
      files: files.map((f, i) => ({ key: `${i}`, name: f.name, onRemove: () => setFiles(R.splice(files, i, 1, [])) })),
      onPick: (picked: File[]) => setFiles([...files, ...picked]),
    },
    onSubmit: form.onSubmit((v) => sendTurn.mutate(v)),
    onFocusChange: (focused: boolean) => chatComposer.setFocused(focused),
    /// Stops this user's running turn; its stream ends and the history keeps what it saved.
    onStop: canStop ? () => stopTurn.mutate() : undefined,
  };
}

/// Starters only for a project with agents to improve, before the user types or sends, and with no turn running.
function showSuggestions(hidden: boolean, busy: boolean, project: ProjectDetail | null): boolean {
  return !hidden && !busy && project !== null && project.agents.length > 0;
}

/// The running turn's message: the last one the history holds, since the server saves it as the turn starts.
function mkLastSentText(history: ChatHistory): string {
  return R.findLast(history.lines, (line): line is Sent => line.type === "Sent")?.text ?? "";
}
