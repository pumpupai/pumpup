import { Alert, Anchor, Card, Group, Pagination, Paper, Select, Stack, Text } from "@mantine/core";
import { DatePickerInput } from "@mantine/dates";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { Attachments } from "@/ui/screens/agents/Attachments";
import type { ResultGroup } from "./ResultsViewModel";

type Props = DependenciesOf<ApplicationGraph, "useResultsViewModel"> & { projectId: string };

export const ResultsScreen = injectComponent(InternalResultsScreen, ApplicationGraph);

/// The files the project's agents published: the agent and date filters, then one card per publish, newest first.
function InternalResultsScreen(p: Props) {
  const vm = p.useResultsViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page
      size={PAGE_WIDTH}
      subtitle={
        <Stack gap="sm">
          <Text c="dimmed">The files your agents published for the team, newest first.</Text>
          <Group gap="sm">
            <Select
              clearable
              data={vm.agentOptions}
              onChange={vm.setAgent}
              placeholder="All agents"
              size="xs"
              value={vm.agent}
              w={200}
            />
            <DatePickerInput
              clearable
              onChange={vm.setDateRange}
              placeholder="Date range"
              size="xs"
              type="range"
              value={vm.dateRange}
              w={230}
            />
          </Group>
        </Stack>
      }
      title="Results"
    >
      {vm.error && (
        <Alert color="red" title="Failed to load results">
          {vm.error}
        </Alert>
      )}
      {vm.empty && (
        <Card padding="lg" radius="sm" variant="surface">
          <Text c="dimmed" size="sm">
            {vm.emptyText}
          </Text>
        </Card>
      )}
      <Stack gap="md">
        {vm.groups.map((g) => (
          <PublishCard group={g} key={g.key} />
        ))}
      </Stack>
      {vm.pageCount > 1 && <Pagination mt="md" onChange={vm.setPage} total={vm.pageCount} value={vm.page} />}
    </Page>
  );
}

/// One publish: the agent, a link to its run and the time on top, its files as cards under it.
function PublishCard(p: { group: ResultGroup }) {
  const g = p.group;
  return (
    <Paper p="md" radius="md" withBorder>
      {/* The time at the right; on a narrow screen it wraps to its own line. */}
      <Group gap="xs" justify="space-between" mb="sm">
        <Group gap="xs">
          <Text fw={500} size="sm">
            {g.agentName}
          </Text>
          <Text c="dimmed" size="sm">
            ·
          </Text>
          <Anchor component={Link} href={g.runHref} size="sm">
            {g.runName}
          </Anchor>
        </Group>
        <Text c="dimmed" size="sm">
          {g.when}
        </Text>
      </Group>
      <Attachments attachments={g.files} />
    </Paper>
  );
}
