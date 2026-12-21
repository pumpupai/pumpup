import type { ObjectId } from "@/rpc/runtime";
import type { ConnectionStatus, McpConnectionRow, McpProvider } from "@/rpc/types";
import { relative } from "@/ui/common/time";
import { mkIconUrl, providerOf } from "./providers";

/// One MCP connection as the SPA shows it, on the settings page and the agent picker.
export type ConnectionCard = {
  id: ObjectId;
  name: string;
  label: string;
  host: string;
  iconUrl: string;
  status: ConnectionStatus;
  connectedBy: string;
  connectedAgo: string;
  byline: string;
  oauth: boolean;
};

/// Per-status badge, and the admin's retry button (none when ACTIVE).
export const STATUS_BADGE: Record<ConnectionStatus, { label: string; color: string; retry: string | null }> = {
  ACTIVE: { label: "Connected", color: "green", retry: null },
  PENDING: { label: "Pending", color: "gray", retry: "Resume" },
  REAUTH_REQUIRED: { label: "Needs reconnect", color: "orange", retry: "Reconnect" },
};

/// A connection row as the SPA shows it: provider name and logo, or the host for a custom URL.
export function mkConnectionCard(providers: McpProvider[], row: McpConnectionRow): ConnectionCard {
  const provider = providerOf(providers, row.provider);
  const host = new URL(row.mcpUrl).host;
  const connectedBy = `Connected by ${row.connectedByName ?? "a former member"}`;
  const connectedAgo = relative(row.updatedAt);
  return {
    id: row.id,
    name: provider?.name ?? host,
    label: row.label,
    host,
    iconUrl: provider?.iconUrl ?? mkIconUrl(provider?.domain ?? host),
    status: row.status,
    connectedBy,
    connectedAgo,
    byline: `${connectedBy} · ${connectedAgo}`,
    oauth: row.oauth,
  };
}
