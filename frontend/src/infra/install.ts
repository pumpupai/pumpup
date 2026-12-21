import type { PWAInstallElement } from "@khmyznikov/pwa-install";
import { config } from "./config";

/// Matches the installed app in whatever display mode its manifest gave it (standalone, minimal-ui, …).
export const INSTALLED_APP_QUERY = "not all and (display-mode: browser)";

declare global {
  // biome-ignore lint/style/useConsistentTypeDefinitions: augmenting Window needs interface merging
  interface Window {
    /// Chrome's install prompt, held by `index.html` until the install dialog mounts.
    installPrompt?: BeforeInstallPromptEvent;
  }
}

/// Loads and mounts the `<pwa-install>` dialog, handing it any prompt Chrome offered during boot.
export async function doMountInstallDialog() {
  await import("@khmyznikov/pwa-install");
  const el = document.createElement("pwa-install") as PWAInstallElement;
  // Its default is /manifest.json
  el.manifestUrl = "/manifest.webmanifest";
  el.externalPromptEvent = window.installPrompt ?? null;
  // No auto-popup in local dev; `showDialog` still opens it
  el.manualApple = config.isLocal;
  el.manualChrome = config.isLocal;
  el.useLocalStorage = true;
  doExpireInstallDismissal();
  document.body.append(el);
}

const HIDE_KEY = "pwa-hide-install";
const HIDDEN_AT_KEY = "pwa-hide-install-at";
const HIDE_FOR_MS = 7 * 24 * 60 * 60 * 1000;

/// Lets the dialog auto-show again a week after the user closed it.
function doExpireInstallDismissal() {
  // The library stores only a flag; the first boot that sees it starts the week
  const hiddenAt = Number(localStorage.getItem(HIDDEN_AT_KEY) ?? Date.now());
  if (localStorage.getItem(HIDE_KEY) !== "true") {
    localStorage.removeItem(HIDDEN_AT_KEY);
  } else if (Date.now() - hiddenAt > HIDE_FOR_MS) {
    localStorage.removeItem(HIDE_KEY);
    localStorage.removeItem(HIDDEN_AT_KEY);
  } else {
    localStorage.setItem(HIDDEN_AT_KEY, String(hiddenAt));
  }
}
