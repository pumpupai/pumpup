import type { PlatformHooks } from "@/platform/types";
import { useCurrentUser, useIsAdmin, useSignOut } from "./auth/AuthProvider";
import { useBillingGate } from "./billing";
import { useInboxNotifications, usePush, usePushSignOut, useUnreadNotificationsCount } from "./notifications/hooks";

/// Cloud implementation of non-view platform hooks and flags (safe to import from ViewModels).
export const platformHooks: PlatformHooks = {
  useCurrentUser,
  useIsAdmin,
  useSignOut,
  usePush,
  usePushSignOut,
  useUnreadNotificationsCount,
  useInboxNotifications,
  useBillingGate,
  billingEnabled: true,
  notificationsEnabled: true,
  defaultSettingsPath: "/account",
  cloudSettingsPaths: new Set(["/account", "/organization", "/slack"]),
};
