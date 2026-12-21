import type Knock from "@knocklabs/client";
import { initializeApp } from "firebase/app";
/// getToken is deprecated, but Knock's FCM channel needs a registration token.
import { getMessaging, getToken } from "firebase/messaging";
import { Observable } from "react-obsidian";
import { isPushCapable, mkTokens } from "@/infra/push";
import type { PushState, WebPush } from "@/platform/types";
import { cloudConfig } from "../config";

/// This browser's FCM token while push is on here — kept so a reload re-syncs only what Disable didn't turn off.
const TOKEN_KEY = "pumpup:push-token";

/// Cloud browser push model backed by Firebase Cloud Messaging and Knock channel data.
export class FcmWebPush implements WebPush {
  /// Settled by `sync` once the shell mounts.
  readonly state = new Observable<PushState>(mkInitialState());

  /// Asks for permission, then adds this browser's token to the user's Knock channel data.
  async enable(knock: Knock): Promise<void> {
    const permission = await Notification.requestPermission();
    if (permission !== "granted") {
      this.state.value = permission === "denied" ? "denied" : "off";
      return;
    }
    await this.doRegisterToken(knock, localStorage.getItem(TOKEN_KEY));
  }

  /// Removes this browser's token from Knock.
  async disable(knock: Knock): Promise<void> {
    const tokens = await doReadTokens(knock);
    await doWriteTokens(knock, mkTokens(tokens, undefined, localStorage.getItem(TOKEN_KEY) ?? undefined));
    localStorage.removeItem(TOKEN_KEY);
    this.state.value = "off";
  }

  /// Once per shell mount while push is on here: swaps the stored token for the current one, which FCM may have rotated.
  async sync(knock: Knock): Promise<void> {
    const stored = localStorage.getItem(TOKEN_KEY);
    if (stored && isPushCapable() && Notification.permission === "granted") {
      await this.doRegisterToken(knock, stored);
    }
  }

  /// Puts this browser's current token in Knock in place of `stored`, and keeps it as the new stored token.
  private async doRegisterToken(knock: Knock, stored: string | null): Promise<void> {
    const serviceWorkerRegistration = await navigator.serviceWorker.ready;
    const messaging = getMessaging(initializeApp(cloudConfig.firebase));
    const token = await getToken(messaging, { vapidKey: cloudConfig.firebaseVapidKey, serviceWorkerRegistration });
    const tokens = await doReadTokens(knock);
    await doWriteTokens(knock, mkTokens(tokens, token, stored ?? undefined));
    localStorage.setItem(TOKEN_KEY, token);
    this.state.value = "on";
  }
}

/// A stored token means push is on here, so the UI shows "on" before `sync` settles.
function mkInitialState(): PushState {
  const permission = isPushCapable() ? Notification.permission : "default";
  switch (permission) {
    case "denied":
      return "denied";
    case "granted":
      return localStorage.getItem(TOKEN_KEY) ? "on" : "off";
    default:
      return "off";
  }
}

async function doReadTokens(knock: Knock): Promise<string[]> {
  const read = knock.user.getChannelData<{ tokens: string[] }>({ channelId: cloudConfig.knockFcmChannelId });
  const data = await read.catch(() => ({ data: { tokens: [] } }));
  return data.data.tokens;
}

async function doWriteTokens(knock: Knock, tokens: string[]): Promise<void> {
  await knock.user.setChannelData({ channelId: cloudConfig.knockFcmChannelId, channelData: { tokens } });
}
