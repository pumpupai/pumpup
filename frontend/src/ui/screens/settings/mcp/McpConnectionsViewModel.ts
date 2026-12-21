import { useDisclosure } from "@mantine/hooks";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import type { ObjectId } from "@/rpc/runtime";
import type { McpService } from "@/services/McpService";
import { type ConnectionCard, mkConnectionCard } from "@/ui/common/mcp/connectionCard";
import { useMcpProviders } from "@/ui/common/mcp/providers";
import { useReconnect } from "@/ui/common/mcp/useReconnect";

export type McpConnectionsVM = ReturnType<typeof useMcpConnectionsViewModel>;

/// The Settings › Connections view — the org's MCP connections and the admin's actions on them.
export function useMcpConnectionsViewModel(rpc: Rpc, mcpService: McpService) {
  const list = rpc.mcpConnections.list.useQuery({});
  const providers = useMcpProviders(rpc);
  const isAdmin = useIsAdmin();
  const [opened, { open, close }] = useDisclosure(false);
  const disconnect = useMutation({
    mutationFn: (id: ObjectId) => mcpService.disconnect(id),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  const providerList = providers.data?.items ?? [];
  const reconnect = useReconnect(mcpService, providerList);
  const cards = list.data ? R.map(list.data.items, (r) => mkConnectionCard(providerList, r)) : [];

  function remove(card: ConnectionCard) {
    modals.openConfirmModal({
      title: `Remove ${card.name}?`,
      children: `Agents using it must drop it first. Nothing is revoked at ${card.name}.`,
      labels: { confirm: "Remove", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: () =>
        disconnect.mutate(card.id, { onSuccess: () => notifications.show({ message: `Removed ${card.name}` }) }),
    });
  }

  return {
    error: list.error?.message ?? providers.error?.message ?? null,
    loading: list.isPending || providers.isPending,
    empty: list.data?.items.length === 0,
    cards,
    isAdmin,
    busy: reconnect.busy || disconnect.isPending,
    picker: { opened, open, close },
    retry: reconnect.retry,
    replace: reconnect.replace,
    remove,
  };
}
