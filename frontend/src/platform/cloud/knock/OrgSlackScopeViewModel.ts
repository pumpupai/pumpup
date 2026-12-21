import { useCallback } from "react";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { KNOCK_TOKEN_STALE_MS } from "../config";

export type OrgSlackScopeVM = ReturnType<typeof useOrgSlackScopeViewModel>;

/// The org's admin-only Slack token (system.slackToken), undefined until it loads, and its in-place refresh.
export function useOrgSlackScopeViewModel(rpc: Rpc) {
  const token = rpc.system.slackToken.useQuery({}, { staleTime: KNOCK_TOKEN_STALE_MS });
  // stable, so a re-render of the page doesn't hand KnockProvider a new callback
  const refresh = useCallback(() => refreshOrgSlackToken(rpc), [rpc]);
  return { token: token.data, refresh };
}

/// In-place refresh of the org token when the SDK flags expiry (BE TTL is 1 day).
async function refreshOrgSlackToken(rpc: Rpc): Promise<string> {
  const resp = await rpc.system.slackToken.query({});
  return resp.userToken;
}
