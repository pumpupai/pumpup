import { platformHooks } from "@platform/hooks";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { type PushStatus, usePush } from "@/hooks/usePush";
import type { WebPush } from "@/platform/types";

export type PreferencesVM = ReturnType<typeof usePreferencesViewModel>;

/// The push row's button; none while the browser blocks notifications.
type PushButton = { label: string; disabled: boolean; loading: boolean; onClick: () => void };

/// Settings → Preferences: the link to the hosted notification preferences, and push on this device.
export function usePreferencesViewModel(rpc: Rpc, webPush: WebPush) {
  const prefs = rpc.system.notificationPreferencesUrl.useQuery(
    {},
    { enabled: platformHooks.notificationsEnabled, staleTime: Infinity },
  );
  const push = usePush(webPush);
  return {
    notificationsEnabled: platformHooks.notificationsEnabled,
    /// Undefined until the BE signs it.
    preferencesUrl: prefs.data?.url,
    push: { description: PUSH_DESCRIPTIONS[push.status], button: mkPushButton(push) },
  };
}

const PUSH_DESCRIPTIONS: Record<PushStatus, string> = {
  on: "Get a system notification here when an agent needs you.",
  off: "Get a system notification here when an agent needs you.",
  needsInstall: "On iPhone and iPad, add Pump Up to your Home Screen first.",
  denied: "Notifications are blocked. Allow them in this browser's site settings.",
  unsupported: "This browser does not support push notifications.",
};

function mkPushButton(push: ReturnType<typeof usePush>): PushButton | null {
  switch (push.status) {
    case "on":
      return { label: "Disable", disabled: false, loading: push.busy, onClick: push.disable };
    case "off":
      return { label: "Enable", disabled: false, loading: push.busy, onClick: push.enable };
    case "needsInstall":
      return { label: "How to install", disabled: false, loading: false, onClick: push.enable };
    case "unsupported":
      return { label: "Enable", disabled: true, loading: false, onClick: push.enable };
    case "denied":
      return null;
  }
}
