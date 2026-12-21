import { useCallback } from "react";
import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";
import { KNOCK_TOKEN_STALE_MS } from "../config";

export type ProjectSlackScopeVM = ReturnType<typeof useProjectSlackScopeViewModel>;

/// One project's owner-gated Slack token (projects.slackToken), undefined until it loads, and its in-place refresh.
export function useProjectSlackScopeViewModel(rpc: Rpc, projectId: ObjectId) {
  const token = rpc.projects.slackToken.useQuery({ id: projectId }, { staleTime: KNOCK_TOKEN_STALE_MS });
  // stable per project, so a re-render of the page doesn't hand KnockProvider a new callback
  const refresh = useCallback(() => refreshProjectSlackToken(rpc, projectId), [rpc, projectId]);
  return { token: token.data, refresh };
}

/// In-place refresh of a project token when the SDK flags expiry (BE TTL is 1 day).
async function refreshProjectSlackToken(rpc: Rpc, projectId: ObjectId): Promise<string> {
  const resp = await rpc.projects.slackToken.query({ id: projectId });
  return resp.userToken;
}
