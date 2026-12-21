import { platformHooks } from "@platform/hooks";
import type { PushHookState, PushStatus, WebPush } from "@/platform/types";

export type { PushStatus };

export function usePush(webPush: WebPush): PushHookState {
  return platformHooks.usePush(webPush);
}
