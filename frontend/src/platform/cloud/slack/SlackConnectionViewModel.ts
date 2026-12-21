import { useKnockSlackClient, useSlackAuth } from "@knocklabs/react";
import { modals } from "@mantine/modals";
import { cloudConfig } from "../config";

export type SlackConnectionVM = ReturnType<typeof useSlackConnectionViewModel>;

/// Knock's OAuth callback stores the workspace token on the tenant, then sends the browser back here.
const REDIRECT_URL = `${window.location.origin}/settings/slack`;

/// The org's Slack workspace connection: its status, and connect / disconnect for an admin. Must run inside
/// `OrgSlackScope`.
export function useSlackConnectionViewModel() {
  const { connectionStatus, errorLabel } = useKnockSlackClient();
  const { buildSlackAuthUrl, disconnectFromSlack } = useSlackAuth(cloudConfig.slackClientId, REDIRECT_URL);

  /// Full-page hop to Slack's consent screen; Knock's callback returns to REDIRECT_URL.
  function connect() {
    window.location.assign(buildSlackAuthUrl());
  }

  function confirmDisconnect() {
    modals.openConfirmModal({
      title: "Disconnect Slack?",
      children: "Projects stop posting to Slack until an admin connects it again. Their channel picks are kept.",
      labels: { confirm: "Disconnect", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: disconnectFromSlack,
    });
  }

  return {
    badge: STATUS_BADGE[connectionStatus],
    errorLabel,
    connected: connectionStatus === "connected",
    busy: connectionStatus === "connecting" || connectionStatus === "disconnecting",
    connect,
    confirmDisconnect,
  };
}

/// SlackKit's status union — the package does not export its `ConnectionStatus` type.
type ConnectionStatus = ReturnType<typeof useKnockSlackClient>["connectionStatus"];

const STATUS_BADGE: Record<ConnectionStatus, { label: string; color: string }> = {
  connecting: { label: "Checking", color: "gray" },
  connected: { label: "Connected", color: "green" },
  disconnected: { label: "Not connected", color: "gray" },
  disconnecting: { label: "Disconnecting", color: "gray" },
  error: { label: "Error", color: "red" },
};
