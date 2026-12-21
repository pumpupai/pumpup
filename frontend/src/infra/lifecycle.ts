import { PlatformGraph } from "@platform/PlatformGraph";
import { Obsidian } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph.ts";
import { backendConfig } from "@/infra/backend.ts";
import { FE_BUILD_HASH } from "@/infra/buildVersion";
import type { AnalyticsService } from "@/platform/types";
import { rpc } from "@/rpc/client";
import { configureRpc } from "@/rpc/runtime";
import { log, queryClient, versionMismatched } from "./index";
import { INSTALLED_APP_QUERY } from "./install";
import { startLive } from "./live";
import { fetchPublicConfig } from "./publicConfig";

/// Fetch boot info from the BE before React mounts.
async function connectBE(analyticsService: AnalyticsService) {
  // todo - update backend object setter with system info
  const sysInfo = await rpc.system.info.query({});
  log.info("system.info:", { version: sysInfo.version });
  backendConfig.systemInfo = sysInfo;

  const installed = window.matchMedia(INSTALLED_APP_QUERY).matches;
  analyticsService.identify(sysInfo, installed);
}

/// core app startup (non-react) — runs before React mounts. Anything that needs
/// to block the first render goes here.
export async function startup() {
  log.log("=== APP STARTUP DEBUG ===");
  log.info("Pump Up starting");

  // Safety net: lazy-chunk 404 after a deploy → force a fresh page load.
  window.addEventListener("vite:preloadError", (e) => {
    e.preventDefault();
    log.warn("vite:preloadError → reloading", e);
    window.location.reload();
  });

  // Obtain platform singletons from DI before initializing analytics and auth.
  const platform = Obsidian.obtain(PlatformGraph);
  const authService = platform.authService();
  const analyticsService = platform.analyticsService();

  // Load unauthenticated runtime config from BE before initializing analytics and auth.
  const publicConfig = await fetchPublicConfig();
  analyticsService.init(publicConfig);

  // Boot auth — rehydrates session or redirects to login (redirect hangs so React never mounts unauth).
  await authService.init(publicConfig);
  const email = authService.signedInEmail();
  if (email) {
    log.info(`Signed in as ${email}`);
  }

  // Wire the rpc runtime — must happen before any rpc.* call (incl. connectBE).
  configureRpc({
    baseUrl: "/rpc",
    queryClient,
    getAccessToken: () => authService.getAccessToken(),
    onAuthFailure: () => authService.redirectToSignIn(),
    buildHash: FE_BUILD_HASH,
    onVersionMismatch: () => {
      versionMismatched.value = true;
    },
  });

  // load DI
  const _ = Obsidian.obtain(ApplicationGraph);

  await connectBE(analyticsService);

  // Tab-lifetime nudge stream — after connectBE, whose system.info provisions a first-login tenant + user;
  // a parallel first request would race that insert.
  startLive();
}
