import { PlatformGraph } from "@platform/PlatformGraph";
import { Observable, Obsidian } from "react-obsidian";
import * as R from "remeda";
import type { Toast } from "@/rpc/types";
import { config } from "./config";

export { queryClient } from "./queryClient";
// reexports
export { config };

// --- Logging ---
/// `log` keeps our console abstraction; on cloud production builds each call also forwards to remote logging.
function mkLog() {
  const levels = { log: "info", info: "info", warn: "warn", error: "error", debug: "debug" } as const;
  return R.mapValues(levels, (level, fn) => (message: string, ...rest: unknown[]): void => {
    // biome-ignore lint/suspicious/noConsole: the one sanctioned console sink — all app logging funnels here.
    console[fn](message, ...rest);
    Obsidian.obtain(PlatformGraph).analyticsService().log(level, message, rest);
  });
}

export const log = mkLog();

/// `true` once the BE has reported a newer FE build hash than the one this tab loaded.
/// Set from rpc runtime `onVersionMismatch`; read by `<UpdateAvailableBanner>` via `useObserver`.
export const versionMismatched = new Observable(false);

/// `true` while the tab's `live.watch` nudge stream is open; the sidebar shows Live / Reconnecting… from it.
/// Set from `infra/live.ts`, read via `useObserver`.
export const liveConnected = new Observable(false);

/// The latest toast nudge from `live.watch`, each a fresh object; `LiveToasts` subscribes. Set from `infra/live.ts`.
export const toastNudge = new Observable<Toast | null>(null);
