import type { InboxFeedState, PushHookState, WebPush } from "@/platform/types";

/// Push is disabled on OSS builds.
export function usePush(_webPush: WebPush): PushHookState {
  return {
    status: "unsupported",
    installed: false,
    busy: false,
    enable: () => undefined,
    disable: () => undefined,
  };
}

export function usePushSignOut(_webPush: WebPush): () => Promise<void> {
  return async () => undefined;
}

/// TODO(phase-2): Wire Mongo-backed agent notes unread count via RPC.
export function useUnreadNotificationsCount(): number {
  return 0;
}

/// TODO(phase-2): Wire Mongo-backed agent notes feed via RPC (`notes.list`, `notes.markRead`, `notes.archive`).
export function useInboxNotifications(): InboxFeedState {
  return {
    items: [],
    loading: false,
    unreadCount: 0,
    markAsRead: () => undefined,
    markAsArchived: () => undefined,
    archiveAll: () => undefined,
  };
}
