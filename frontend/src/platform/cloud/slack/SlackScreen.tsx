import { Avatar, Badge, Box, Button, Flex, Group, Paper, Stack, Text, Tooltip } from "@mantine/core";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import slackLogo from "@/assets/slack.svg";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import { CloudGraph } from "../CloudGraph";
import { OrgSlackScope } from "../knock/KnockSlackScope";

/// The Slack pane — the org's one workspace connection. Admins connect or disconnect it; members see who to ask.
/// Each project picks its channels in its own Settings.
export function SlackScreen() {
  const isAdmin = useIsAdmin();
  return (
    <Stack gap="md">
      <Text c="dimmed" size="sm">
        Connect your Slack workspace once. Each project then picks its channels on its Connections page.
      </Text>
      {isAdmin ? (
        <OrgSlackScope>
          <SlackConnectionCard />
        </OrgSlackScope>
      ) : (
        <SlackCard
          status={
            <Text c="dimmed" size="sm">
              An organization admin manages the Slack connection.
            </Text>
          }
        />
      )}
    </Stack>
  );
}

type ConnectionCardProps = DependenciesOf<CloudGraph, "useSlackConnectionViewModel">;

const SlackConnectionCard = injectComponent(InternalSlackConnectionCard, CloudGraph);

/// The admin's card: live status from SlackKit, plus Connect or Disconnect.
function InternalSlackConnectionCard(p: ConnectionCardProps) {
  const vm = p.useSlackConnectionViewModel();
  return (
    <SlackCard
      action={
        vm.connected ? (
          <Button color="red" disabled={vm.busy} onClick={vm.confirmDisconnect} size="xs" variant="subtle">
            Disconnect
          </Button>
        ) : (
          <Button loading={vm.busy} onClick={vm.connect} size="xs">
            Connect Slack
          </Button>
        )
      }
      status={
        <Tooltip disabled={!vm.errorLabel} label={vm.errorLabel}>
          <Badge color={vm.badge.color} variant="light">
            {vm.badge.label}
          </Badge>
        </Tooltip>
      }
    />
  );
}

/// One integration row, in the MCP Connections style: logo, name + status, what it does, and the action.
function SlackCard(p: { status: ReactNode; action?: ReactNode }) {
  return (
    <Paper p="md" variant="surface">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Group gap="sm" wrap="nowrap">
          <Avatar alt="" radius="sm" src={slackLogo} />
          <Box>
            <Group gap="xs">
              <Text fw={600}>Slack</Text>
              {p.status}
            </Group>
            <Text c="dimmed" size="sm">
              Approval and information requests post to each project's channels.
            </Text>
          </Box>
        </Group>
        {p.action}
      </Flex>
    </Paper>
  );
}
