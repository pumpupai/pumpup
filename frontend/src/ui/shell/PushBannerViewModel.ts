import { usePush } from "@/hooks/usePush";
import type { WebPush } from "@/platform/types";

export type PushBannerVM = ReturnType<typeof usePushBannerViewModel>;

/// The installed app's push banner: push is why people install Pump Up, so inside the installed app the banner stays,
/// with no dismiss, until push is on for this device.
export function usePushBannerViewModel(webPush: WebPush) {
  const push = usePush(webPush);
  return {
    shown: push.installed && push.status === "off",
    busy: push.busy,
    enable: push.enable,
  };
}
