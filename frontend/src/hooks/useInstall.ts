import type { PWAInstallElement } from "@khmyznikov/pwa-install";
import { useMediaQuery } from "@mantine/hooks";
import { INSTALLED_APP_QUERY } from "@/infra/install";

/// Installing Pump Up as an app: opens the install dialog for this browser. Null inside the installed app itself.
export function useInstall(): (() => void) | null {
  const standalone = useMediaQuery(INSTALLED_APP_QUERY);
  return standalone ? null : showInstallDialog;
}

/// Opens the `<pwa-install>` dialog mounted after boot, even after the user dismissed it this session.
export function showInstallDialog() {
  document.querySelector<PWAInstallElement>("pwa-install")?.showDialog(true);
}
