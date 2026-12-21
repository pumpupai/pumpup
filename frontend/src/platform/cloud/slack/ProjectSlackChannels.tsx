import {
  Alert,
  Button,
  Card,
  type ComboboxItem,
  type ComboboxLikeRenderOptionInput,
  Group,
  Loader,
  MultiSelect,
  Paper,
  Skeleton,
  Stack,
  TagsInput,
  Text,
} from "@mantine/core";
import { Lock } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import type { ObjectId } from "@/rpc/runtime";
import { CloudGraph } from "../CloudGraph";

type Props = DependenciesOf<CloudGraph, "useProjectSlackChannelsViewModel"> & { projectId: ObjectId };

export const ProjectSlackChannels = injectComponent(InternalProjectSlackChannels, CloudGraph);

/// The project's Slack channel picker, or why it can't show: still checking, a broken connection, or no workspace
/// connected yet. Must render inside `ProjectSlackScope`.
function InternalProjectSlackChannels(p: Props) {
  const vm = p.useProjectSlackChannelsViewModel(p.projectId);

  /// One channel in the dropdown, with a lock on a private channel.
  function renderOption(item: ComboboxLikeRenderOptionInput<ComboboxItem>) {
    return (
      <Group gap={6} wrap="nowrap">
        <Text size="sm">{item.option.label}</Text>
        {vm.isPrivate(item.option.value) && <Lock size={12} />}
      </Group>
    );
  }

  if (vm.checking) {
    return <Skeleton h={36} />;
  }
  if (vm.workspaceError) {
    return (
      <Alert color="red" title="Slack connection problem">
        <Group gap="sm" justify="space-between">
          <Text size="sm">{vm.workspaceError}</Text>
          <Button component={Link} href={vm.settingsHref} size="xs" variant="default">
            Open Slack settings
          </Button>
        </Group>
      </Alert>
    );
  }
  if (!vm.workspaceConnected) {
    return (
      <Paper p="md" variant="surface">
        <Group gap="sm" justify="space-between">
          <Text c="dimmed" size="sm">
            Slack isn't connected yet.
          </Text>
          <Button component={Link} href={vm.settingsHref} size="xs" variant="default">
            Connect Slack
          </Button>
        </Group>
      </Paper>
    );
  }
  return (
    <Card padding="lg" radius="md" variant="surface">
      <Stack gap="md" maw={560}>
        {vm.saveError && <Alert color="red">{vm.saveError}</Alert>}
        <MultiSelect
          data={vm.options}
          description="Every request posts to each channel here."
          disabled={vm.busy}
          label="Channels"
          nothingFoundMessage="No matching channels"
          onChange={vm.onChannelsChange}
          placeholder={vm.placeholder}
          renderOption={renderOption}
          rightSection={vm.busy ? <Loader size={14} /> : undefined}
          searchable
          value={vm.value}
        />
        <TagsInput
          description="Slack member IDs. In Slack: profile, ⋮, Copy member ID."
          disabled={vm.busy}
          label="Direct messages"
          onChange={vm.onMembersChange}
          placeholder="U0123ABC"
          value={vm.memberIds}
        />
      </Stack>
    </Card>
  );
}
