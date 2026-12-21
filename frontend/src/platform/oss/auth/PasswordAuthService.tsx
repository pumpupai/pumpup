import { MantineProvider } from "@mantine/core";
import ReactDOM from "react-dom/client";
import type { AuthService, PublicConfig } from "@/platform/types";
import { cssVariablesResolver, theme } from "@/theme";
import { OssLoginScreen } from "./OssLoginScreen";

const TOKEN_KEY = "pumpup_oss_token";

/// OSS auth service backed by `POST /public/auth/login` and a localStorage Bearer JWT.
export class PasswordAuthService implements AuthService {
  readonly orgMembersSettingsPath = null;
  private token: string | null = null;

  /// Rehydrates a stored JWT from localStorage, or mounts the login screen until sign-in succeeds.
  async init(_cfg: PublicConfig): Promise<void> {
    const stored = window.localStorage.getItem(TOKEN_KEY);
    if (stored) {
      this.token = stored;
      return;
    }
    const token = await promptForLogin();
    window.localStorage.setItem(TOKEN_KEY, token);
    this.token = token;
  }

  /// Returns the current Bearer JWT or throws if no session is active.
  async getAccessToken(): Promise<string> {
    if (!this.token) {
      throw new Error("No active session");
    }
    return this.token;
  }

  /// Clears the stored JWT and reloads so `init()` shows the login screen.
  redirectToSignIn(): void {
    window.localStorage.removeItem(TOKEN_KEY);
    this.token = null;
    window.location.reload();
  }

  /// Clears the stored JWT and reloads to the login screen.
  async signOut(): Promise<void> {
    this.redirectToSignIn();
  }

  signedInEmail(): string | undefined {
    return undefined;
  }
}

function promptForLogin(): Promise<string> {
  const container = document.getElementById("root");
  if (!container) {
    return Promise.reject(new Error("Missing #root element"));
  }
  const root = ReactDOM.createRoot(container);
  return new Promise((resolve) => {
    function handleSuccess(token: string) {
      root.unmount();
      resolve(token);
    }

    root.render(
      <MantineProvider cssVariablesResolver={cssVariablesResolver} theme={theme}>
        <OssLoginScreen onSuccess={handleSuccess} />
      </MantineProvider>,
    );
  });
}
