import { Button, Group, Menu, Stack, Text, Title } from "@mantine/core";
import { Clock, Plus } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { EditWithAssistantButton } from "@/ui/common/components/EditWithAssistantButton";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { TriggerCard } from "@/ui/common/components/TriggerCard";
import { AgentWebhook } from "@/ui/screens/agents/AgentTriggers";
import type { ScheduleTrigger, TriggersVM } from "./TriggersViewModel";

type Props = DependenciesOf<ApplicationGraph, "useTriggersViewModel"> & { projectId: string };

export const TriggersScreen = injectComponent(InternalTriggersScreen, ApplicationGraph);

/// How the project's runs start, a section per kind — schedules, webhooks — each a card per item with the same
/// header.
function InternalTriggersScreen(p: Props) {
  const vm = p.useTriggersViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page
      size={PAGE_WIDTH}
      subtitle={
        <Text c="dimmed" lh="md">
          Triggers start your agents' runs.
        </Text>
      }
      title="Triggers"
    >
      <Stack gap="xl">
        <Section
          action={vm.canChat ? <EditWithAssistantButton onClick={vm.editSchedules} /> : null}
          description="Run an agent on a repeating timetable."
          empty={vm.noSchedules}
          emptyText="No schedules yet."
          title="Schedules"
        >
          {vm.schedules.map((schedule) => (
            <ScheduleCard key={schedule.key} schedule={schedule} />
          ))}
        </Section>
        <Section
          action={vm.canAddWebhook ? <AddWebhook vm={vm} /> : null}
          description="Run an agent when another system calls its URL. The request body is the run's input."
          empty={vm.noWebhooks}
          emptyText="No webhooks yet."
          title="Webhooks"
        >
          {vm.webhooks.map((agent) => (
            <AgentWebhook detail={agent} key={agent.id} />
          ))}
        </Section>
      </Stack>
    </Page>
  );
}

/// One kind of trigger: its title and what it does with its action at the right, then its cards or a line saying there
/// are none.
function Section(p: {
  title: string;
  description: string;
  action: ReactNode;
  empty: boolean;
  emptyText: string;
  children: ReactNode;
}) {
  return (
    <Stack gap="sm">
      <Group align="flex-end" justify="space-between" wrap="nowrap">
        <Stack gap={2}>
          <Title fw={500} order={2} size="h4">
            {p.title}
          </Title>
          <Text c="dimmed" size="sm">
            {p.description}
          </Text>
        </Stack>
        {p.action}
      </Group>
      {p.empty ? (
        <Text c="dimmed" size="sm">
          {p.emptyText}
        </Text>
      ) : (
        p.children
      )}
    </Stack>
  );
}

/// One schedule: when it fires and the agent it starts. Read-only: the Assistant changes it.
function ScheduleCard(p: { schedule: ScheduleTrigger }) {
  return <TriggerCard icon={Clock} note={p.schedule.note} title={p.schedule.label} />;
}

/// "Add webhook", with a menu of the agents that have none; picking one turns its webhook on, and its card appears.
function AddWebhook(p: { vm: TriggersVM }) {
  const { vm } = p;
  return (
    <Menu position="bottom-end">
      <Menu.Target>
        <Button
          color="gray"
          flex="0 0 auto"
          leftSection={<Plus size={14} />}
          loading={vm.addingWebhook}
          size="xs"
          variant="default"
        >
          Add webhook
        </Button>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>Start a run of</Menu.Label>
        {vm.webhookChoices.map((choice) => (
          <Menu.Item key={choice.id} onClick={choice.onAdd}>
            {choice.name}
          </Menu.Item>
        ))}
      </Menu.Dropdown>
    </Menu>
  );
}
