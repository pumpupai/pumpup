import type { Clerk } from "@clerk/clerk-js";
import { ui } from "@clerk/ui";
import type { AuthService, PublicConfig } from "@/platform/types";
import { cloudConfig } from "../config";

/// Installed `@clerk/clerk-js` version, baked in by vite.config.ts — the CDN script is pinned to it.
declare const __CLERK_JS_VERSION__: string;
/// SRI hash of the installed `clerk.browser.js` — the browser rejects a CDN file that differs.
declare const __CLERK_JS_INTEGRITY__: string;

/// Cloud auth service backed by Clerk JS loaded from the instance's Frontend API CDN.
export class ClerkAuthService implements AuthService {
  readonly orgMembersSettingsPath = "organization/organization-members";
  private _clerk!: Clerk;

  /// The preloaded Clerk instance — definitely-assigned after `init()` resolves.
  get clerk(): Clerk {
    return this._clerk;
  }

  /// Load Clerk with its prebuilt UI (rehydrates the session from cookies). If no user is signed in,
  /// redirect to Clerk's hosted Account Portal and hang so React never mounts unauth.
  async init(_cfg: PublicConfig): Promise<void> {
    this._clerk = await loadClerk();
    // the UI goes in here: <ClerkProvider> skips it for an instance that is already loaded (clerk/javascript#8569)
    await this._clerk.load({ ui: { ClerkUI: ui.ClerkUI } });
    if (!this._clerk.user) {
      void this._clerk.redirectToSignIn();
      await new Promise(() => {});
    }
  }

  /// Returns the active Clerk session JWT for RPC calls, or throws to trigger `redirectToSignIn`.
  async getAccessToken(): Promise<string> {
    const token = await this._clerk.session?.getToken();
    if (!token) {
      throw new Error("No active Clerk session");
    }
    return token;
  }

  /// Redirects to Clerk's hosted sign-in page.
  redirectToSignIn(): void {
    void this._clerk.redirectToSignIn();
  }

  /// Signed-in user's primary email for startup logging.
  signedInEmail(): string | undefined {
    return this._clerk.user?.primaryEmailAddress?.emailAddress;
  }
}

/// clerk-js from the instance's Frontend API host (clerk.pumpup.com in Cloud), at the installed version.
function loadClerk(): Promise<Clerk> {
  const host = atob(cloudConfig.clerkPublishableKey.split("_")[2]).slice(0, -1);
  const script = document.createElement("script");
  script.src = `https://${host}/npm/@clerk/clerk-js@${__CLERK_JS_VERSION__}/dist/clerk.browser.js`;
  script.integrity = __CLERK_JS_INTEGRITY__;
  script.crossOrigin = "anonymous";
  script.dataset.clerkPublishableKey = cloudConfig.clerkPublishableKey;
  document.head.append(script);
  return new Promise((resolve, reject) => {
    // biome-ignore lint/style/noNonNullAssertion: the script sets window.Clerk before onload fires
    script.onload = () => resolve(window.Clerk!);
    script.onerror = reject;
  });
}
