import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";
import type {
  McpConnectHeaderInput,
  McpConnectionRow,
  McpConnectStartInput,
  McpConnectStartResult,
  McpReplaceHeaderInput,
  UrlResp,
} from "@/rpc/types";

/// Workspace MCP connection writes. A write that is done at once refreshes the connection list; an OAuth start or
/// reconnect is done only once the consent popup returns, so its caller refreshes with `refreshList`.
export class McpService {
  constructor(private readonly rpc: Rpc) {}

  /// Starts an OAuth connect: the result holds the consent screen's URL.
  connectStart(input: McpConnectStartInput): Promise<McpConnectStartResult> {
    return this.rpc.mcpConnections.connectStart.mutate(input);
  }

  async connectWithHeader(input: McpConnectHeaderInput): Promise<McpConnectionRow> {
    const row = await this.rpc.mcpConnections.connectWithHeader.mutate(input);
    await this.refreshList();
    return row;
  }

  async connectWithoutAuth(input: McpConnectStartInput): Promise<McpConnectionRow> {
    const row = await this.rpc.mcpConnections.connectWithoutAuth.mutate(input);
    await this.refreshList();
    return row;
  }

  /// Starts an OAuth reconnect: the result is the consent screen's URL.
  reconnect(id: ObjectId): Promise<UrlResp> {
    return this.rpc.mcpConnections.reconnect.mutate({ id });
  }

  async replaceHeader(input: McpReplaceHeaderInput): Promise<McpConnectionRow> {
    const row = await this.rpc.mcpConnections.replaceHeader.mutate(input);
    await this.refreshList();
    return row;
  }

  async disconnect(id: ObjectId): Promise<void> {
    await this.rpc.mcpConnections.disconnect.mutate({ id });
    await this.refreshList();
  }

  async refreshList(): Promise<void> {
    await this.rpc.mcpConnections.list.invalidate();
  }
}
