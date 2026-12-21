import type { Rpc } from "@/graphs/ApplicationGraph";
import type { McpProvider } from "@/rpc/types";

/// The MCP servers we list; the backend's HTTP cache headers keep refetches off the network.
export function useMcpProviders(rpc: Rpc) {
  return rpc.mcpConnections.providers.useQuery({});
}

export function providerOf(providers: McpProvider[], key: string | null): McpProvider | undefined {
  return providers.find((p) => p.key === key);
}

/// The listed provider whose MCP host matches `url`'s; undefined for an unlisted or unparseable URL.
export function providerOfUrl(providers: McpProvider[], url: string): McpProvider | undefined {
  const host = URL.parse(url)?.host;
  return providers.find((p) => new URL(p.mcpUrl).host === host);
}

/// Google s2 favicon for a domain (a custom row uses its mcpUrl host).
export function mkIconUrl(domain: string): string {
  return `https://www.google.com/s2/favicons?domain=${encodeURIComponent(domain)}&sz=64`;
}
