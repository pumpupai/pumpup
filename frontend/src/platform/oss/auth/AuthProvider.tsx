import type { ReactNode } from "react";
import { Obsidian } from "react-obsidian";
import { initialOf } from "@/common/utils";
import { backendConfig } from "@/infra/backend";
import type { CurrentUser } from "@/platform/types";
import { PlatformGraph } from "../PlatformGraph";

/// Pass-through root provider on OSS (no auth provider).
export function AuthProvider(p: { children: ReactNode }) {
  return <>{p.children}</>;
}

/// Derives display fields from `backendConfig.systemInfo` (populated before React mounts).
export function useCurrentUser(): CurrentUser | null {
  try {
    const info = backendConfig.systemInfo;
    const displayName = info.name || info.email;
    const firstName = info.name ? (info.name.split(" ")[0] ?? null) : null;
    return {
      displayName,
      firstName,
      email: info.email,
      initial: initialOf(firstName || info.email),
      imageUrl: "",
    };
  } catch {
    return null;
  }
}

/// True when the signed-in OSS user holds `ADMIN` role from `system.info`.
export function useIsAdmin(): boolean {
  try {
    return backendConfig.systemInfo.role === "ADMIN";
  } catch {
    return false;
  }
}

/// Returns the sign-out handler from `PlatformGraph`.
export function useSignOut(): () => Promise<void> {
  return () => Obsidian.obtain(PlatformGraph).authService().signOut();
}
