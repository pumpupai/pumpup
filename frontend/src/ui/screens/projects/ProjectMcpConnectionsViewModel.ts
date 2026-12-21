import { useDisclosure } from "@mantine/hooks";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useObserver } from "react-obsidian";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import type { ChatTurns } from "@/models/ChatTurns";
import type { ObjectId } from "@/rpc/runtime";
import type { ProjectDetail } from "@/rpc/types";
import type { McpService } from "@/services/McpService";
import type { ProjectService } from "@/services/ProjectService";
import type { WorkspaceConnection } from "@/ui/common/mcp/ConnectPickerViewModel";
import { type ConnectionCard, mkConnectionCard, STATUS_BADGE } from "@/ui/common/mcp/connectionCard";
import { useMcpProviders } from "@/ui/common/mcp/providers";
import { useReconnect } from "@/ui/common/mcp/useReconnect";

/// One connection card: logo, name, and unless connected the status badge and the admin's retry button.
export type ConnectionOption = {
  id: ObjectId;
  name: string;
  iconUrl: string;
  badge: { label: string; color: string } | null;
  retryLabel: string | null;
  removeLabel: string;
};

export type ProjectMcpConnectionsVM = ReturnType<typeof useProjectMcpConnectionsViewModel>;

/// The project's Connections — the connections on this project, and the owner's add and remove. Adding offers the workspace's
/// live connections; an admin can also connect a new service from the same modal.
export function useProjectMcpConnectionsViewModel(
  rpc: Rpc,
  assistantChat: ChatTurns,
  projectService: ProjectService,
  mcpService: McpService,
  project: ProjectDetail,
) {
  const list = rpc.mcpConnections.list.useQuery({});
  const providers = useMcpProviders(rpc);
  const isOwner = useIsProjectOwner(rpc, project.id);
  const isAdmin = useIsAdmin();
  const [running] = useObserver(assistantChat.running);
  const [opened, { open, close }] = useDisclosure(false);
  const addConnection = useMutation({
    mutationFn: (connectionId: ObjectId) => projectService.addConnection(project.id, connectionId),
    onError: showError,
  });
  const removeConnection = useMutation({
    mutationFn: (connectionId: ObjectId) => projectService.removeConnection(project.id, connectionId),
    onError: showError,
  });
  const busy = addConnection.isPending || removeConnection.isPending;

  const providerList = providers.data?.items ?? [];
  const reconnect = useReconnect(mcpService, providerList);
  const cards = R.map(list.data?.items ?? [], (r) => mkConnectionCard(providerList, r));
  const byId = R.indexBy(cards, (c) => c.id);
  // byId is empty until the list loads
  const bound = R.pipe(
    project.mcpConnections,
    R.filter((c) => c in byId),
    R.map((c) => byId[c]),
  );
  const needReconnect = R.pipe(
    bound,
    R.filter((c) => c.status === "REAUTH_REQUIRED"),
    R.map((c) => c.name),
  );
  // a connection that is not live would stop the project's runs, so it is not offered
  const workspaceConnections = R.pipe(
    cards,
    R.filter((c) => c.status === "ACTIVE"),
    R.map((c) => mkWorkspaceConnection(c, project.mcpConnections.includes(c.id))),
    R.sortBy((c) => c.added),
  );
  // the server takes one chat turn at a time, and the chat's tool replaces the whole set
  const turnRunning = running.has(project.id);

  /// Adds one of the workspace's connections from the modal's list.
  function attachExisting(connection: WorkspaceConnection) {
    doAttach(connection.id, () => onAttached(connection.name));
  }

  /// Adds a connection to the project: one from the workspace, or an API-key or no-auth one the picker just connected.
  function doAttach(id: ObjectId, onSuccess?: () => void) {
    addConnection.mutate(id, { onSuccess });
  }

  function onAttached(name: string) {
    close();
    notifications.show({ color: "green", message: `Added ${name} to this project` });
  }

  function remove(option: ConnectionOption) {
    modals.openConfirmModal({
      title: `Remove ${option.name} from this project?`,
      children: "This project's agents lose its tools. It stays connected for the rest of the workspace.",
      labels: { confirm: "Remove", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: () => doRemove(option),
    });
  }

  function doRemove(option: ConnectionOption) {
    removeConnection.mutate(option.id, {
      onSuccess: () => notifications.show({ message: `Removed ${option.name} from this project` }),
    });
  }

  return {
    loading: list.isPending || providers.isPending,
    error: list.error?.message ?? providers.error?.message ?? null,
    empty: list.isSuccess && R.isEmpty(bound),
    options: R.map(bound, (c) => mkOption(c, isAdmin)),
    reconnectWarning: mkReconnectWarning(needReconnect, isAdmin),
    isAdmin,
    canRemove: isOwner,
    removeDisabled: turnRunning || busy,
    addConnectionDisabled: !isOwner || turnRunning,
    picker: { opened, open, close },
    workspace: {
      connections: workspaceConnections,
      attach: attachExisting,
      busy,
      hint: mkWorkspaceHint(isAdmin, list.isSuccess && R.isEmpty(workspaceConnections)),
    },
    attachNew: (id: ObjectId) => doAttach(id),
    remove,
    retry: (option: ConnectionOption) => reconnect.retry(byId[option.id]),
    retryDisabled: reconnect.busy,
    replace: reconnect.replace,
  };
}

/// "Linear", "Linear and Notion", "Linear, Notion and Stripe".
const LIST = new Intl.ListFormat("en", { type: "conjunction" });

function mkOption(card: ConnectionCard, isAdmin: boolean): ConnectionOption {
  const { id, name, iconUrl } = card;
  const status = STATUS_BADGE[card.status];
  const badge = card.status === "ACTIVE" ? null : status;
  const retryLabel = isAdmin ? status.retry : null;
  return { id, name, iconUrl, badge, retryLabel, removeLabel: `Remove ${name}` };
}

function mkWorkspaceConnection(card: ConnectionCard, added: boolean): WorkspaceConnection {
  const { id, name, iconUrl, connectedBy, connectedAgo } = card;
  return { id, name, iconUrl, connectedBy, connectedAgo, added };
}

/// What the modal tells someone who can't connect a new service; an admin has the picker below instead.
function mkWorkspaceHint(isAdmin: boolean, noneAddable: boolean): string | null {
  if (isAdmin) {
    return null;
  }
  return noneAddable
    ? "No connections in this workspace yet. Ask an organization admin to add one."
    : "Ask an organization admin to add new services.";
}

/// "Linear needs" / "Linear and Notion need" reconnecting; null when every bound connection is usable. An admin has
/// the button on the card.
function mkReconnectWarning(names: string[], isAdmin: boolean): string | null {
  const who = LIST.format(names);
  const [verb, them] = names.length === 1 ? ["needs", "it"] : ["need", "them"];
  const ask = isAdmin ? "" : " Ask an organization admin to reconnect.";
  return R.isEmpty(names) ? null : `${who} ${verb} reconnecting — the agents can't use ${them} until then.${ask}`;
}

function showError(e: Error) {
  notifications.show({ color: "red", message: e.message });
}
