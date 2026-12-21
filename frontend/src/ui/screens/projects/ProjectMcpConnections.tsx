import {
  ActionIcon,
  Alert,
  Avatar,
  Badge,
  Button,
  Card,
  Flex,
  Group,
  SimpleGrid,
  Skeleton,
  Stack,
  Text,
  Title,
} from "@mantine/core";
import { CircleAlert, Plus, X } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { ProjectDetail } from "@/rpc/types";
import { ConnectPickerModal } from "@/ui/common/mcp/ConnectPickerModal";
import { ReplaceHeaderModal } from "@/ui/common/mcp/ReplaceHeaderModal";
import type { ConnectionOption, ProjectMcpConnectionsVM } from "./ProjectMcpConnectionsViewModel";

type Props = DependenciesOf<ApplicationGraph, "useProjectMcpConnectionsViewModel"> & { project: ProjectDetail };

export const ProjectMcpConnections = injectComponent(InternalProjectMcpConnections, ApplicationGraph);

/// The Connections page: what a connection gives the project's agents, the connections this project has, and Add connection.
function InternalProjectMcpConnections(p: Props) {
  const vm = p.useProjectMcpConnectionsViewModel(p.project);
  return (
    <Stack gap="md">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Stack gap="xs">
          <Title order={2} size="h4">
            This project's connections
          </Title>
          <Text c="dimmed" size="sm">
            Connections let this project's agents read from and act in the services you already use, such as Notion,
            Linear or Stripe.
          </Text>
        </Stack>
        <Button disabled={vm.addConnectionDisabled} leftSection={<Plus size={16} />} onClick={vm.picker.open}>
          Add connection
        </Button>
      </Flex>
      <BoundConnections vm={vm} />
      <ConnectPickerModal
        canAddNew={vm.isAdmin}
        onClose={vm.picker.close}
        onConnected={vm.attachNew}
        opened={vm.picker.opened}
        projectId={p.project.id}
        workspace={vm.workspace}
      />
      <ReplaceHeaderModal replace={vm.replace} />
    </Stack>
  );
}

/// The connections bound to this project, with a warning when any need reconnecting.
function BoundConnections(p: { vm: ProjectMcpConnectionsVM }) {
  const { vm } = p;
  if (vm.loading) {
    return <Skeleton h={36} />;
  }
  if (vm.error) {
    return <Alert color="red">{vm.error}</Alert>;
  }
  if (vm.empty) {
    return (
      <Text c="dimmed" size="sm">
        None yet.
      </Text>
    );
  }
  return (
    <Stack gap="sm">
      <SimpleGrid cols={{ base: 1, sm: 2, lg: 3 }} spacing="xs">
        {vm.options.map((o) => (
          <ConnectionCard key={o.id} option={o} vm={vm} />
        ))}
      </SimpleGrid>
      {vm.reconnectWarning && (
        <Alert color="orange" icon={<CircleAlert size={18} />} title="Reconnect needed">
          {vm.reconnectWarning}
        </Alert>
      )}
    </Stack>
  );
}

/// One bound connection: logo, name, the status badge and the admin's retry unless connected, and the owner's remove.
function ConnectionCard(p: { option: ConnectionOption; vm: ProjectMcpConnectionsVM }) {
  const { option, vm } = p;
  return (
    <Card padding="sm" radius="md" variant="surface">
      <Group gap="sm" justify="space-between" wrap="nowrap">
        <Group gap="sm" wrap="nowrap">
          <Avatar radius="sm" size="sm" src={option.iconUrl} />
          <Text size="sm">{option.name}</Text>
          {option.badge && (
            <Badge color={option.badge.color} size="xs" variant="light">
              {option.badge.label}
            </Badge>
          )}
        </Group>
        <Group gap="xs" wrap="nowrap">
          {option.retryLabel && (
            <Button disabled={vm.retryDisabled} onClick={() => vm.retry(option)} size="compact-xs" variant="default">
              {option.retryLabel}
            </Button>
          )}
          {vm.canRemove && (
            <ActionIcon
              aria-label={option.removeLabel}
              color="gray"
              disabled={vm.removeDisabled}
              onClick={() => vm.remove(option)}
              size="sm"
              variant="subtle"
            >
              <X size={14} />
            </ActionIcon>
          )}
        </Group>
      </Group>
    </Card>
  );
}
