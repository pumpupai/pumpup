import type { FeedEventCallback } from "@knocklabs/client";
import { KnockFeedProvider, useKnockClient, useKnockFeed } from "@knocklabs/react";
import { type ReactNode, useEffect } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { useLocation } from "wouter";
import { log } from "@/infra";
import { showToast } from "@/ui/common/LiveToasts";
import { CloudGraph } from "../CloudGraph";
import { cloudConfig } from "../config";
import { KnockScope } from "../knock/KnockScope";
import type { PlatformGraph } from "../PlatformGraph";
import type { FcmWebPush } from "./FcmWebPush";

type Props = DependenciesOf<[CloudGraph, PlatformGraph], "webPush" | "useAppKnockFeedViewModel"> & {
  projectId: string | null;
  children: ReactNode;
};

export const AppFeed = injectComponent(InternalAppFeed, CloudGraph);

/// The agent notes feed (Knock's `agent-notes` workflow) around the shell.
function InternalAppFeed(p: Props) {
  const vm = p.useAppKnockFeedViewModel();
  const feedOptions = {
    source: "agent-notes",
    archived: "exclude" as const,
    mode: "rich" as const,
    trigger_data: p.projectId ? { projectId: p.projectId } : undefined,
  };

  return (
    <KnockScope refresh={vm.refresh} token={vm.token}>
      <KnockFeedProvider defaultFeedOptions={feedOptions} feedId={cloudConfig.knockFeedChannelId}>
        <FeedSync webPush={p.webPush} />
        {p.children}
      </KnockFeedProvider>
    </KnockScope>
  );
}

/// Loads the notes feed, toasts each new note in real time and syncs this browser's push token.
function FeedSync(p: { webPush: FcmWebPush }) {
  const [, navigate] = useLocation();
  const knock = useKnockClient();
  const { feedClient } = useKnockFeed();

  useEffect(() => {
    p.webPush.sync(knock).catch((e) => log.warn("push sync failed", e));
  }, [knock, p.webPush]);

  useEffect(() => {
    feedClient.fetch();
    const since = new Date().toISOString();
    const onRealtime: FeedEventCallback = (payload) => {
      for (const item of payload.items.filter((i) => i.inserted_at > since)) {
        showToast(`Note: ${item.data?.title}`, String(item.data?.path), navigate);
      }
    };
    feedClient.on("items.received.realtime", onRealtime);
    return () => feedClient.off("items.received.realtime", onRealtime);
  }, [feedClient, navigate]);

  return null;
}
