import { useCallback } from "react";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { RpcError } from "@/rpc/runtime";
import { KNOCK_TOKEN_STALE_MS } from "../config";

export type AppKnockFeedVM = ReturnType<typeof useAppKnockFeedViewModel>;

/// The user's Knock token (system.notificationToken), undefined until it loads, and its in-place refresh.
export function useAppKnockFeedViewModel(rpc: Rpc) {
  // The shell waits on the token, so a failed fetch throws to the app's error boundary rather than leaving it blank;
  // a 401 doesn't, as `onAuthFailure` is already redirecting to sign-in.
  const token = rpc.system.notificationToken.useQuery(
    {},
    { staleTime: KNOCK_TOKEN_STALE_MS, throwOnError: isNotAuthError },
  );
  // stable, so a re-render of the shell doesn't hand KnockProvider a new callback
  const refresh = useCallback(() => refreshUserToken(rpc), [rpc]);
  return { token: token.data, refresh };
}

/// False for a 401, which the RPC runtime's `onAuthFailure` already handles.
function isNotAuthError(e: Error) {
  return !(e instanceof RpcError && e.status === 401);
}

/// In-place token refresh when the SDK flags expiry (BE TTL is 1 day).
async function refreshUserToken(rpc: Rpc): Promise<string> {
  const resp = await rpc.system.notificationToken.query({});
  return resp.userToken;
}
