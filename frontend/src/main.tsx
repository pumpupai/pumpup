import ReactDOM from "react-dom/client";
import { doMountInstallDialog, INSTALLED_APP_QUERY } from "@/infra/install";
import { startup } from "@/infra/lifecycle";
import { doListenPushClicks } from "@/infra/push";
import { App } from "./App";

// Safari has no native Temporal; the RPC runtime hydrates every timestamp with it. Only fetched where it's missing.
if (!("Temporal" in globalThis)) {
  await import("temporal-polyfill/global");
}

// static startup (non-react)
await startup();

// boot up React
// biome-ignore lint/style/noNonNullAssertion: root element guaranteed by index.html
ReactDOM.createRoot(document.getElementById("root")!).render(<App />);

// Only once the app is up, so it never opens over the boot spinner; the installed app never loads it
if (!window.matchMedia(INSTALLED_APP_QUERY).matches) {
  void doMountInstallDialog();
}

if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("/sw.js").catch(() => {});
  doListenPushClicks();
}
