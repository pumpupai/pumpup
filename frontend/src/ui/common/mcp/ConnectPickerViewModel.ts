import { isNotEmpty, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import type { ObjectId } from "@/rpc/runtime";
import type {
  McpConnectHeaderInput,
  McpConnectionRow,
  McpConnectStartInput,
  McpProvider,
  StaticHeader,
} from "@/rpc/types";
import type { McpService } from "@/services/McpService";
import { mkConnectionCard } from "@/ui/common/mcp/connectionCard";
import { openConsentPopup } from "@/ui/common/mcp/consentPopup";
import { mkIconUrl, providerOfUrl, useMcpProviders } from "@/ui/common/mcp/providers";

/// One directory row: the provider plus its logo.
export type ProviderRow = McpProvider & { iconUrl: string };

/// One live workspace connection in the picker; `added` means it is already on this project.
export type WorkspaceConnection = {
  id: ObjectId;
  name: string;
  iconUrl: string;
  connectedBy: string;
  connectedAgo: string;
  added: boolean;
};

/// The project page's section of the picker: the workspace's connections, and what to tell someone who can't add new ones.
export type WorkspaceSection = {
  connections: WorkspaceConnection[];
  attach: (connection: WorkspaceConnection) => void;
  busy: boolean;
  hint: string | null;
};

/// `canAddNew` is false for a non-admin. An OAuth connection joins project `projectId` when its consent lands; `onConnected`
/// gets each new API-key or no-auth connection, which is live at once.
export type ConnectPickerArgs = {
  onClose: () => void;
  canAddNew: boolean;
  projectId?: ObjectId;
  onConnected?: (id: ObjectId) => void;
  workspace?: WorkspaceSection;
};

/// The header fields of an API-key connect or reconnect.
export type HeaderValues = { headerName: string; headerValue: string };

/// How a custom URL connects: OAuth, an API key header, or no auth.
type Auth = "oauth" | "apiKey" | "none";

export const HEADER_DEFAULTS: HeaderValues = { headerName: "Authorization", headerValue: "" };
export const HEADER_RULES = {
  headerName: isNotEmpty("Enter a header name"),
  headerValue: isNotEmpty("Enter a header value"),
};

export type ConnectPickerVM = ReturnType<typeof useConnectPickerViewModel>;

/// The Add connection picker: one search over the workspace's connections and the provider directory, and the form
/// for a custom URL. It mounts with the modal, so each opening starts fresh.
export function useConnectPickerViewModel(rpc: Rpc, mcpService: McpService, args: ConnectPickerArgs) {
  const { onClose, canAddNew, projectId, onConnected, workspace } = args;
  const providers = useMcpProviders(rpc);
  const [search, setSearch] = useState("");
  const [customOpen, setCustomOpen] = useState(false);
  const customForm = useForm({
    initialValues: { mcpUrl: "", auth: "oauth" as Auth, ...HEADER_DEFAULTS },
    validate: {
      mcpUrl: isNotEmpty("Enter an MCP server URL"),
      // the header fields count only while API key is picked
      headerName: (v, values) => (values.auth === "apiKey" ? HEADER_RULES.headerName(v) : null),
      headerValue: (v, values) => (values.auth === "apiKey" ? HEADER_RULES.headerValue(v) : null),
    },
  });

  const connectStart = useMutation({
    mutationFn: (input: McpConnectStartInput) => mcpService.connectStart(input),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  const active = {
    onSuccess: onConnectedActive,
    onError: (e: Error) => notifications.show({ color: "red", message: e.message }),
  };
  const connectWithHeader = useMutation({
    mutationFn: (input: McpConnectHeaderInput) => mcpService.connectWithHeader(input),
    ...active,
  });
  const connectWithoutAuth = useMutation({
    mutationFn: (input: McpConnectStartInput) => mcpService.connectWithoutAuth(input),
    ...active,
  });

  const providerList = providers.data?.items ?? [];
  const query = search.trim().toLowerCase();
  const allWorkspace = workspace?.connections ?? [];
  const workspaceRows = R.filter(allWorkspace, (c) => matchesQuery(c.name, query));
  const directoryRows = R.pipe(
    providerList,
    R.filter((p) => canAddNew && matchesQuery(p.name, query)),
    R.map((p): ProviderRow => ({ ...p, iconUrl: p.iconUrl ?? mkIconUrl(p.domain) })),
  );

  /// The OAuth path: the popup opens on the click, and the provider's URL follows when the RPC answers. The landing
  /// in the popup adds the connection to the project.
  async function startConsent(provider: string | null, mcpUrl: string) {
    const popup = openConsentPopup();
    const started = await popup?.follow(connectStart.mutateAsync({ provider, mcpUrl }), projectId);
    if (started) {
      await mcpService.refreshList();
      onClose();
    }
  }

  /// A pasted URL on a listed provider's host connects as that provider.
  function connectCustom(values: { mcpUrl: string; auth: Auth } & HeaderValues) {
    const mcpUrl = values.mcpUrl.trim();
    const provider = providerOfUrl(providerList, mcpUrl)?.key ?? null;
    switch (values.auth) {
      case "oauth":
        startConsent(provider, mcpUrl);
        break;
      case "apiKey":
        connectWithHeader.mutate({ provider, mcpUrl, header: mkHeader(values) });
        break;
      case "none":
        connectWithoutAuth.mutate({ provider, mcpUrl });
        break;
    }
  }

  /// An API-key or no-auth connect is live at once: no consent screen.
  function onConnectedActive(row: McpConnectionRow) {
    onConnected?.(row.id);
    onClose();
    notifications.show({ color: "green", message: `Connected ${mkConnectionCard(providerList, row).name}` });
  }

  return {
    busy: connectStart.isPending || connectWithHeader.isPending || connectWithoutAuth.isPending,
    search,
    setSearch,
    /// Nothing to search when a non-admin's workspace has no connections.
    showSearch: canAddNew || !R.isEmpty(allWorkspace),
    workspaceRows,
    showWorkspace: !R.isEmpty(workspaceRows),
    directoryRows,
    showDirectory: !R.isEmpty(directoryRows),
    noMatches: query !== "" && R.isEmpty(workspaceRows) && R.isEmpty(directoryRows),
    customOpen,
    openCustom: () => setCustomOpen(true),
    closeCustom: () => setCustomOpen(false),
    customForm,
    apiKey: customForm.values.auth === "apiKey",
    connect: (p: McpProvider) => startConsent(p.key, p.mcpUrl),
    connectCustom: customForm.onSubmit(connectCustom),
  };
}

function matchesQuery(name: string, query: string): boolean {
  return name.toLowerCase().includes(query);
}

export function mkHeader(values: HeaderValues): StaticHeader {
  return { name: values.headerName.trim(), value: values.headerValue.trim() };
}
