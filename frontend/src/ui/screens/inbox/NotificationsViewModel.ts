import { useMatches } from "@mantine/core";
import pluralize from "pluralize";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { type InboxNoteItem, useInboxNotifications } from "@/hooks/useInboxNotifications";
import { mkRunQuestion, useOpenChatWith } from "@/hooks/useOpenChatWith";
import type { ChatComposer } from "@/models/ChatComposer";
import { objectId } from "@/rpc/runtime";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { relative } from "@/ui/common/time";

/// The `?note=` selection param — the open notification's item id.
const NOTE_PARAM = "note";

export type NotificationsVM = ReturnType<typeof useNotificationsViewModel>;

export type NoteRow = {
  id: string;
  title: string;
  body: string;
  path: string;
  time: string;
  unread: boolean;
  selected: boolean;
  onOpen: () => void;
  onDismiss: () => void;
  /// Opens the project's chat with a question about the note's run.
  onDiscuss: () => void;
};

/// The Inbox's Notifications tab: the project's agent notes from the notifications adapter,
/// beside the open one's detail. Opening a note marks it read; dismissing archives it. Selection lives in `?note=`.
export function useNotificationsViewModel(rpc: Rpc, chatComposer: ChatComposer, projectId: string) {
  const { get, set } = useQueryFilters();
  // Under `sm` the list and the detail share one pane: the list shows until a row is tapped.
  const mobile = useMatches({ base: true, sm: false });
  const feed = useInboxNotifications();

  const selected = get(NOTE_PARAM);
  const chat = useOpenChatWith(rpc, chatComposer, objectId(projectId));

  function open(item: InboxNoteItem) {
    set({ [NOTE_PARAM]: item.id });
    feed.markAsRead(item.id);
  }

  function dismiss(item: InboxNoteItem) {
    set({ [NOTE_PARAM]: null });
    feed.markAsArchived(item.id);
  }

  function dismissAll() {
    set({ [NOTE_PARAM]: null });
    feed.archiveAll();
  }

  function mkRow(item: InboxNoteItem): NoteRow {
    return {
      id: item.id,
      title: item.title,
      body: item.body,
      path: item.path,
      time: relative(item.insertedAt),
      unread: !item.read,
      selected: item.id === selected,
      onOpen: () => open(item),
      onDismiss: () => dismiss(item),
      // A note names no run, so its title stands for it.
      onDiscuss: () => chat.openWith(mkRunQuestion(item.title, item.path)),
    };
  }

  const rows = feed.items.map(mkRow);
  return {
    rows,
    /// The list's note in place of rows: loading, or no notes; null shows the rows.
    listNote: feed.loading ? "Loading…" : rows.length === 0 ? "No notifications." : null,
    /// The owner's "Discuss with Assistant" on the open note; a member has no chat.
    canChat: chat.canChat,
    /// The list's heading: how many notes it holds.
    countLabel: pluralize("notification", rows.length, true),
    /// The open note; null with none open.
    viewing: rows.find((r) => r.selected) ?? null,
    dismissAll,
    // Phones only: the detail's close returns to the list.
    onCloseDetail: mobile ? () => set({ [NOTE_PARAM]: null }) : undefined,
  };
}
