import { useState } from "react";
import type { ChatSuggestion } from "@/ui/common/components/Chat";

/// The starter messages over a chat's message box: a click sends one, and they hide once the user sends, types (the
/// page calls `hide` from its form's changes) or clicks the tray's x, until the page opens again. The page decides when
/// else they stay closed (a turn running, a project being made); `ChatDock` disables them while they slide away.
export function useStarters(texts: readonly string[], send: (text: string) => void, startHidden: boolean) {
  const [hidden, setHidden] = useState(startHidden);

  function sendStarter(text: string) {
    setHidden(true);
    send(text);
  }

  return {
    hidden,
    hide: () => setHidden(true),
    suggestions: texts.map((text): ChatSuggestion => ({ text, onSend: () => sendStarter(text) })),
  };
}
