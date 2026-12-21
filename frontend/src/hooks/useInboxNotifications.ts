import { platformHooks } from "@platform/hooks";
import type { InboxFeedState, InboxNoteItem } from "@/platform/types";

export type { InboxNoteItem };

export function useInboxNotifications(): InboxFeedState {
  return platformHooks.useInboxNotifications();
}
