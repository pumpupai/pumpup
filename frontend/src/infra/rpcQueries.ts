import type { UseQueryOptions } from "@tanstack/react-query";
import type { RpcError } from "@/rpc/runtime";

/// One RPC query as options for TanStack's `useQueries`, where a view model needs one call per item of a list.
/// Keyed like the generated `useQuery` (`["rpc", name, input]`), so both share a cache entry and the live
/// stream's `["rpc"]` refresh reaches it.
export function rpcQueryOptions<I, O>(
  name: string,
  call: (input: I) => Promise<O>,
  input: I,
  opts?: Omit<UseQueryOptions<O, RpcError>, "queryKey" | "queryFn">,
): UseQueryOptions<O, RpcError> {
  return { queryKey: ["rpc", name, input], queryFn: () => call(input), ...opts };
}
