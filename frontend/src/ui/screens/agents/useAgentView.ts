import { useLocalStorage } from "@mantine/hooks";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";

/// The two peer views over an agent's sessions.
export type AgentView = "board" | "list";

/// Parse a raw `?view=` / stored value to a known view, else null (also drops the retired "inbox").
function parseAgentView(value: string): AgentView | null {
  return value === "board" || value === "list" ? value : null;
}

/// The agent's active view: a URL `?view=` wins (deep-links), else the user's last per-agent
/// choice (persisted in localStorage), else Board. `setView` owns validation (callers pass the raw
/// control string, no casts), records the choice, and reflects it in the URL.
export function useAgentView(agentId: string) {
  const { get, set } = useQueryFilters();
  const [prefs, setPrefs] = useLocalStorage<Record<string, AgentView>>({
    key: "pumpup:agent-view",
    defaultValue: {},
    getInitialValueInEffect: false,
  });
  // Stored prefs re-parse too — pre-unification storage can still hold "inbox".
  const view = parseAgentView(get("view")) ?? parseAgentView(prefs[agentId] ?? "") ?? "board";
  const setView = (next: string) => {
    const parsed = parseAgentView(next);
    if (!parsed) {
      return;
    }
    setPrefs((p) => ({ ...p, [agentId]: parsed }));
    set({ view: parsed === "board" ? null : parsed });
  };
  return { view, setView };
}
