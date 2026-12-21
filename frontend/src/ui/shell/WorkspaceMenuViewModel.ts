import { platformHooks } from "@platform/hooks";
import { useObserver } from "react-obsidian";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import { useInstall } from "@/hooks/useInstall";
import { liveConnected } from "@/infra";
import type { AnalyticsService, AuthService, WebPush } from "@/platform/types";
import { routes } from "@/routes";

export type WorkspaceMenuVM = ReturnType<typeof useWorkspaceMenuViewModel>;

/// The workspace menu: the signed-in user, installing Pump Up, log out, and the nudge stream's state.
export function useWorkspaceMenuViewModel(
  webPush: WebPush,
  authService: AuthService,
  analyticsService: AnalyticsService,
) {
  const me = useCurrentUser();
  const signOut = platformHooks.useSignOut();
  const disablePushOnSignOut = platformHooks.usePushSignOut(webPush);
  const [connected] = useObserver(liveConnected);
  const install = useInstall();

  /// Sign out, first clearing analytics identity and turning push off on this device, so the
  /// next login starts clean.
  async function doSignOut() {
    analyticsService.reset();
    await disablePushOnSignOut();
    return signOut();
  }

  return {
    me,
    signOut: doSignOut,
    live: connected ? { color: "green", label: "Live" } : { color: "yellow", label: "Reconnecting…" },
    /// Installing Pump Up as an app; null inside the installed app itself.
    install,
    orgMembersHref: authService.orgMembersSettingsPath ? routes.settings(authService.orgMembersSettingsPath) : null,
  };
}
