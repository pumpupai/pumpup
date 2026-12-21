import type Knock from "@knocklabs/client";
import type { FeedItem } from "@knocklabs/client";
import { useKnockClient, useKnockFeed } from "@knocklabs/react";
import { useMediaQuery, useOs } from "@mantine/hooks";
import { notifications } from "@mantine/notifications";
import { useState } from "react";
import { useObserver } from "react-obsidian";
import { showInstallDialog } from "@/hooks/useInstall";
import { INSTALLED_APP_QUERY } from "@/infra/install";
import { isPushCapable, mkPushSupport } from "@/infra/push";
import type { InboxFeedState, InboxNoteItem, PushHookState, PushStatus, WebPush } from "@/platform/types";
import type { ObjectId } from "@/rpc/runtime";
import { FcmWebPush } from "./FcmWebPush";

/// A note's trigger data, as `KnockService` sends it on the `agent-notes` workflow.
type NoteData = { title: string; body: string; path: string; agentId: ObjectId };

/// Web push on this browser: its status, and turning it on or off (a red toast on failure). Inside `KnockProvider`.
export function usePush(webPush: WebPush): PushHookState {
  const knock = useKnockClient();
  const [state] = useObserver(webPush.state);
  const standalone = useMediaQuery(INSTALLED_APP_QUERY);
  const support = mkPushSupport(useOs({ getValueInEffect: false }) === "ios", standalone, isPushCapable());
  const [busy, setBusy] = useState(false);

  async function doToggle(action: (k: Knock) => Promise<void>, failure: string) {
    setBusy(true);
    try {
      await action(knock);
    } catch {
      notifications.show({ color: "red", message: failure });
    } finally {
      setBusy(false);
    }
  }

  const fcm = webPush instanceof FcmWebPush ? webPush : null;
  const status: PushStatus = support === "supported" ? state : support;
  return {
    status,
    installed: standalone === true,
    busy,
    enable:
      support === "needsInstall"
        ? showInstallDialog
        : () => (fcm ? doToggle((k) => fcm.enable(k), "Could not turn on push.") : undefined),
    disable: () => (fcm ? doToggle((k) => fcm.disable(k), "Could not turn off push.") : undefined),
  };
}

/// Returns a sign-out cleanup callback that unregisters this browser's push token if enabled.
export function usePushSignOut(webPush: WebPush): () => Promise<void> {
  const knock = useKnockClient();
  return async () => {
    if (webPush instanceof FcmWebPush && webPush.state.value === "on") {
      // a failed Knock write must not block the sign-out
      await webPush.disable(knock).catch(() => undefined);
    }
  };
}

/// Unread notification count for the currently scoped feed.
export function useUnreadNotificationsCount(): number {
  const { useFeedStore } = useKnockFeed();
  return useFeedStore((s) => s.metadata.unread_count);
}

/// Notifications list and read/archive actions for the Inbox Notifications tab.
export function useInboxNotifications(): InboxFeedState {
  const { feedClient, useFeedStore } = useKnockFeed();
  const rawItems = useFeedStore((s) => s.items);
  const loading = useFeedStore((s) => s.loading);
  const unreadCount = useFeedStore((s) => s.metadata.unread_count);
  const byId = new Map<string, FeedItem>(rawItems.map((i) => [i.id, i]));

  const items: InboxNoteItem[] = rawItems.map((item) => {
    const data = item.data as NoteData;
    return {
      id: item.id,
      title: data.title,
      body: data.body,
      path: data.path,
      insertedAt: item.inserted_at,
      read: item.read_at !== null,
    };
  });

  return {
    items,
    loading,
    unreadCount,
    markAsRead: (id: string) => {
      const item = byId.get(id);
      if (item) {
        feedClient.markAsRead(item);
      }
    },
    markAsArchived: (id: string) => {
      const item = byId.get(id);
      if (item) {
        feedClient.markAsArchived(item);
      }
    },
    archiveAll: () => {
      // The loaded rows only — Knock's bulk archive ignores the feed's project and source filters.
      feedClient.markAsArchived(rawItems);
    },
  };
}
