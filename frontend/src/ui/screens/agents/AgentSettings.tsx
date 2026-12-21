import { Box, Button, Group, Paper, Stack, Text } from "@mantine/core";
import { Trash2 } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { AgentDetail } from "@/rpc/types";
import { EditInChatCard } from "@/ui/common/components/EditInChatCard";
import { Section } from "@/ui/common/components/Section";
import { ContextData } from "@/ui/screens/context/ContextData";
import { AgentNameForm } from "./AgentNameForm";
import { AgentTriggers } from "./AgentTriggers";

/// The agent page's Settings tab — the edit-in-chat card, then titled sections Name · Data · Triggers,
/// and the owner's Danger zone. Instructions and workflow are the Instructions tab.
export function AgentSettings(p: { agent: AgentDetail; isOwner: boolean }) {
  const { agent } = p;
  return (
    <Stack gap="xl">
      <EditInChatCard
        disabled={!p.isOwner}
        edits="Instructions, workflow, checklists and schedule"
        projectId={agent.projectId}
      />
      <Section title="Name">
        <AgentNameForm agent={agent} />
      </Section>
      <Section title="Data">
        <ContextData owner={{ kind: "agent", value: agent }} />
      </Section>
      <Section title="Triggers">
        <AgentTriggers detail={agent} />
      </Section>
      <AgentDangerZone agent={agent} />
    </Stack>
  );
}

const AgentDangerZone = injectComponent(InternalAgentDangerZone, ApplicationGraph);

/// Deleting the agent, which cascades its runs and events. Hidden for anyone but the owner.
function InternalAgentDangerZone(
  p: DependenciesOf<ApplicationGraph, "useAgentActionsViewModel"> & { agent: AgentDetail },
) {
  const vm = p.useAgentActionsViewModel(p.agent);
  if (!vm.isOwner) {
    return null;
  }
  return (
    <Section title="Danger zone">
      <Paper bd="1px solid var(--mantine-color-red-outline)" p="md" radius="md">
        <Group gap="md" justify="space-between">
          <Box>
            <Text fw={500} size="sm">
              Delete this agent
            </Text>
            <Text c="dimmed" size="sm">
              Permanently removes its runs and event history.
            </Text>
          </Box>
          <Button
            color="red"
            leftSection={<Trash2 size={16} strokeWidth={1.5} />}
            onClick={vm.confirmDelete}
            variant="outline"
          >
            Delete agent
          </Button>
        </Group>
      </Paper>
    </Section>
  );
}
