import * as R from "remeda";
import { navigate } from "wouter/use-browser-location";

/// Whether this browser can take web push: iOS only from a Home Screen app.
export type PushSupport = "supported" | "needsInstall" | "unsupported";

/// The browser has every API web push needs.
export function isPushCapable(): boolean {
  return "serviceWorker" in navigator && "PushManager" in window && "Notification" in window;
}

export function mkPushSupport(ios: boolean, standalone: boolean, capable: boolean): PushSupport {
  const blocked = ios && !standalone ? "needsInstall" : "unsupported";
  return capable ? "supported" : blocked;
}

/// `existing` without `remove`, then with `add` — so removing and adding the same token keeps it.
export function mkTokens(existing: string[], add?: string, remove?: string): string[] {
  const kept = existing.filter((t) => t !== remove);
  return R.unique(add ? [...kept, add] : kept);
}

/// Routes a push click to its page: `sw.js` focuses an open Pump Up window and posts it the push's path.
export function doListenPushClicks() {
  navigator.serviceWorker.addEventListener("message", (e) => navigate(e.data.path));
}
