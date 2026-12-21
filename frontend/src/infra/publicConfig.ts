import type { PublicConfig } from "@/platform/types";

declare const __APP_TARGET__: "cloud" | "ce";

const FALLBACK_CONFIG: PublicConfig = {
  target: __APP_TARGET__ === "ce" ? "oss" : "cloud",
  features:
    __APP_TARGET__ === "ce"
      ? { billing: false, notifications: false, push: false }
      : { billing: true, notifications: true, push: true },
};

/// Fetches unauthenticated runtime config from `GET /public/config.json` before auth boots.
/// Falls back to build-time defaults if unreachable (e.g. unit tests or dev without backend).
export async function fetchPublicConfig(): Promise<PublicConfig> {
  try {
    const resp = await fetch("/public/config.json", { cache: "no-store" });
    if (!resp.ok) {
      return FALLBACK_CONFIG;
    }
    return (await resp.json()) as PublicConfig;
  } catch {
    return FALLBACK_CONFIG;
  }
}
