import { notifications } from "@mantine/notifications";
import type { ObjectId } from "@/rpc/runtime";
import type { UrlResp } from "@/rpc/types";

const POPUP_NAME = "mcp-consent";
const POPUP_FEATURES = "popup,width=600,height=760";
const PENDING_ADD = "mcp-consent-pending-add";

/// A new connection to add to a project once its consent lands.
export type PendingAdd = { connectionId: ObjectId; projectId: ObjectId };

/// Opens the popup now, on the user's click, so blockers allow it. Null when the browser blocked it: start nothing.
/// `follow`'s `projectId` adds the new connection to that project when the consent lands.
export function openConsentPopup() {
  const popup = window.open("", POPUP_NAME, POPUP_FEATURES);
  if (!popup) {
    notifications.show({ color: "red", message: "Allow popups for this site to connect." });
    return null;
  }
  return {
    follow: <T extends UrlResp & { id?: ObjectId }>(start: Promise<T>, projectId?: ObjectId) =>
      followConsent(popup, start, projectId),
  };
}

/// Sends the popup to the provider once the RPC answers, and returns the answer. A failed RPC closes the popup: null.
async function followConsent<T extends UrlResp & { id?: ObjectId }>(
  popup: Window,
  start: Promise<T>,
  projectId?: ObjectId,
): Promise<T | null> {
  try {
    const consent = await start;
    // the one popup window means one consent at a time, so each start replaces the entry the landing reads
    if (projectId && consent.id) {
      localStorage.setItem(PENDING_ADD, JSON.stringify({ connectionId: consent.id, projectId }));
    } else {
      localStorage.removeItem(PENDING_ADD);
    }
    // a provider's page must not be able to navigate the app's tab
    popup.opener = null;
    popup.location.href = consent.url;
    return consent;
  } catch {
    popup.close();
    return null;
  }
}

/// Takes the add the latest consent left for the landing, and forgets it. Null when there is none or storage is blocked.
export function takePendingAdd(): PendingAdd | null {
  try {
    const raw = localStorage.getItem(PENDING_ADD);
    localStorage.removeItem(PENDING_ADD);
    return raw ? (JSON.parse(raw) as PendingAdd) : null;
  } catch {
    return null;
  }
}
