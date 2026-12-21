import { type Query, QueryCache, QueryClient } from "@tanstack/react-query";
import { RpcError } from "@/rpc/runtime";

/// App-wide TanStack QueryClient. Shared with the rpc runtime via
/// `configureRpc(...)` in main.tsx.
///
/// Defaults:
/// - 30s freshness window — chats / dashboards refetch on remount but not on every render
/// - 5min cache window — keep data warm while users tab between screens
/// - retry only on 5xx, max 2 attempts — 4xx are usually permanent and retrying them just delays the error
/// - no refetch on window focus — too jumpy for an admin tool
/// - mutations never retry — at-most-once semantics by default; let callers opt in
/// - a 404 or a 403 drops the query's data — see `dropDeleted`
export const queryClient = new QueryClient({
  queryCache: new QueryCache({ onError: dropDeleted }),
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      gcTime: 5 * 60_000,
      retry: (n, e) => e instanceof RpcError && e.status >= 500 && n < 2,
      refetchOnWindowFocus: false,
    },
    mutations: {
      retry: false,
    },
  },
});

/// A refetch that fails keeps its last data; on a 404 the item is gone and on a 403 the caller lost
/// access, so drop it and let the page show "not found". Any other failure keeps the data.
function dropDeleted(e: Error, query: Query<unknown, unknown, unknown>) {
  if (e instanceof RpcError && (e.status === 404 || e.status === 403)) {
    query.setState({ data: undefined, dataUpdatedAt: 0 });
  }
}
