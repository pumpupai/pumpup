import { Alert, Avatar, Badge, Box, Button, Code, Flex, Group, Paper, Skeleton, Stack, Text } from "@mantine/core";
import { Plus } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ConnectPickerModal } from "@/ui/common/mcp/ConnectPickerModal";
import { type ConnectionCard, STATUS_BADGE } from "@/ui/common/mcp/connectionCard";
import { ReplaceHeaderModal } from "@/ui/common/mcp/ReplaceHeaderModal";
import type { McpConnectionsVM } from "./McpConnectionsViewModel";

export const McpConnectionsScreen = injectComponent(InternalMcpConnectionsScreen, ApplicationGraph);

/// The Connections pane — the org's MCP connections and, for admins, the provider picker.
function InternalMcpConnectionsScreen(p: DependenciesOf<ApplicationGraph, "useMcpConnectionsViewModel">) {
  const vm = p.useMcpConnectionsViewModel();
  return (
    <Stack gap="md">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Text c="dimmed" size="sm">
          External tools and services your agents can use, connected once for the whole organization.
        </Text>
        {vm.isAdmin ? (
          <Button leftSection={<Plus size={16} />} onClick={vm.picker.open}>
            Add connection
          </Button>
        ) : (
          <Text c="dimmed" size="sm">
            Ask an organization admin to add connections.
          </Text>
        )}
      </Flex>
      {vm.error && <Alert color="red">{vm.error}</Alert>}
      {vm.loading && <Skeleton h={72} />}
      {vm.empty && (
        <Paper p="lg" variant="surface">
          <Text c="dimmed" size="sm" ta="center">
            No connections yet.
          </Text>
        </Paper>
      )}
      {vm.cards.map((card) => (
        <ConnectionRowView card={card} key={card.id} vm={vm} />
      ))}
      <ConnectPickerModal canAddNew onClose={vm.picker.close} opened={vm.picker.opened} />
      <ReplaceHeaderModal replace={vm.replace} />
    </Stack>
  );
}

/// One connection: logo, name + tool-prefix label, host and byline, status, and the admin's actions.
function ConnectionRowView(p: { card: ConnectionCard; vm: McpConnectionsVM }) {
  const { card, vm } = p;
  const badge = STATUS_BADGE[card.status];
  return (
    <Paper p="md" variant="surface">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Group gap="sm" wrap="nowrap">
          <Avatar alt="" color="initials" name={card.name} radius="sm" src={card.iconUrl} />
          <Box>
            <Group gap="xs">
              <Text fw={600}>{card.name}</Text>
              <Code>{card.label}</Code>
              <Badge color={badge.color} variant="light">
                {badge.label}
              </Badge>
            </Group>
            <Text c="dimmed" size="sm">
              {card.host} · {card.byline}
            </Text>
          </Box>
        </Group>
        {vm.isAdmin && (
          <Group gap="xs" wrap="nowrap">
            {badge.retry && (
              <Button disabled={vm.busy} onClick={() => vm.retry(card)} size="xs" variant="default">
                {badge.retry}
              </Button>
            )}
            <Button color="red" disabled={vm.busy} onClick={() => vm.remove(card)} size="xs" variant="subtle">
              Remove
            </Button>
          </Group>
        )}
      </Flex>
    </Paper>
  );
}
