import { ClerkProvider, useAuth, useClerk, useUser } from "@clerk/react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { initialOf } from "@/common/utils";
import type { CurrentUser } from "@/platform/types";
import { rootClerkAppearance } from "../clerkAppearance";
import { cloudConfig } from "../config";
import { PlatformGraph } from "../PlatformGraph";

type Props = DependenciesOf<PlatformGraph, "authService"> & { children: ReactNode };

export const AuthProvider = injectComponent(InternalAuthProvider, PlatformGraph);

/// Wraps the app root in ClerkProvider and waits until the provider has taken over the preloaded instance.
function InternalAuthProvider(p: Props) {
  return (
    <ClerkProvider
      // @ts-expect-error -- 'simple' is a valid clerk-js runtime theme string (per Clerk docs), but
      // @clerk/ui's bundled types only accept BaseTheme objects (no 'simple' export) — types lag the runtime.
      appearance={rootClerkAppearance}
      Clerk={p.authService.clerk}
      publishableKey={cloudConfig.clerkPublishableKey}
    >
      <ClerkReady>{p.children}</ClerkReady>
    </ClerkProvider>
  );
}

/// Renders the app once Clerk's provider has taken our instance over, so every hook sees the real session and role.
function ClerkReady(p: { children: ReactNode }) {
  // <ClerkLoaded> never re-renders for a preloaded instance; useAuth subscribes to the provider
  const { isLoaded } = useAuth();
  return isLoaded ? p.children : null;
}

/// Derives the header/menu fields from the Clerk user.
export function useCurrentUser(): CurrentUser | null {
  const { user } = useUser();
  if (!user) {
    return null;
  }
  const email = user.primaryEmailAddress?.emailAddress ?? "";
  return {
    displayName: user.fullName ?? email,
    firstName: user.firstName ?? null,
    email,
    initial: initialOf(user.firstName || email),
    imageUrl: user.imageUrl,
  };
}

/// True when the current user is an org admin (Clerk `org:admin` role); `false` while Clerk is still loading.
export function useIsAdmin(): boolean {
  const { has, isLoaded } = useAuth();
  return isLoaded && !!has && has({ role: "org:admin" });
}

/// Returns Clerk's sign-out function.
export function useSignOut(): () => Promise<void> {
  const { signOut } = useClerk();
  return signOut;
}
