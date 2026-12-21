import type { SlackChannelConnection } from "@knocklabs/client";
import { useConnectedSlackChannels, useKnockSlackClient, useSlackChannels } from "@knocklabs/react";
import * as R from "remeda";
import { routes } from "@/routes";
import type { ObjectId } from "@/rpc/runtime";

export type ProjectSlackChannelsVM = ReturnType<typeof useProjectSlackChannelsViewModel>;

/// Stable query options — SlackKit refetches when they change identity.
const CHANNEL_QUERY = {};

/// A Slack connection as Knock's API takes it: a channel, or a member to DM. SlackKit types `user_id` as `null`
/// because its hooks are built for channels only.
type SlackConnection = Omit<SlackChannelConnection, "user_id"> & { user_id?: string | null };

/// The project's Slack destinations: the workspace's channels as picker options, the picked channels, and the Slack
/// members to DM. SlackKit stores both as connections in the channel data of the project's Knock object (`apps/<id>`).
/// Must run inside `ProjectSlackScope`.
export function useProjectSlackChannelsViewModel(projectId: ObjectId) {
  const { connectionStatus, errorLabel } = useKnockSlackClient();
  const channels = useSlackChannels({ queryOptions: CHANNEL_QUERY });
  const connected = useConnectedSlackChannels({
    slackChannelsRecipientObject: { objectId: projectId, collection: "apps" },
  });
  const options = R.pipe(
    channels.data,
    R.sortBy((c) => c.name),
    R.map((c) => ({ value: c.id, label: `#${c.name}` })),
  );
  const value = R.pipe(
    connected.data ?? [],
    R.map((c) => c.channel_id),
    R.filter(R.isNonNullish),
  );
  const memberIds = R.pipe(
    (connected.data ?? []) as SlackConnection[],
    R.map((c) => c.user_id),
    R.filter(R.isNonNullish),
  );
  const privateIds = new Set(
    R.pipe(
      channels.data,
      R.filter((c) => c.is_private),
      R.map((c) => c.id),
    ),
  );

  /// Saves the whole connection list — channels and members together, so saving one kind keeps the other.
  function saveConnections(channelIds: string[], userIds: string[]) {
    const channelConnections: SlackConnection[] = R.map(channelIds, (id) => ({ channel_id: id }));
    const userConnections: SlackConnection[] = R.map(userIds, (id) => ({ user_id: id }));
    // SlackKit passes the list to Knock's channel-data API unchanged; only its type rules out `user_id`
    return connected.updateConnectedChannels([...channelConnections, ...userConnections] as SlackChannelConnection[]);
  }

  return {
    checking: connectionStatus === "connecting",
    workspaceConnected: connectionStatus === "connected",
    // the same failure Settings -> Slack shows on its badge, so both screens agree
    workspaceError: connectionStatus === "error" ? (errorLabel ?? "Slack's connection check failed.") : null,
    settingsHref: routes.settings("slack"),
    options,
    isPrivate: (id: string) => privateIds.has(id),
    value,
    // Mantine shows the placeholder beside the pills too, so only an empty pick gets one
    placeholder: value.length === 0 ? "Pick channels" : undefined,
    // disabled while saving too: each change sends the whole list, so a second pick mid-save would drop the first
    busy: channels.isLoading || connected.loading || connected.updating,
    // SlackKit catches a failed save itself and reports it here
    saveError: connected.error,
    memberIds,
    /// Saves on every change — the picker's value is the project's full channel list.
    onChannelsChange: (ids: string[]) => saveConnections(ids, memberIds),
    /// Saves on every change — each Slack member id gets a DM from the bot.
    onMembersChange: (ids: string[]) => saveConnections(value, ids),
  };
}
