import {
  Alert,
  Anchor,
  Badge,
  Box,
  Button,
  Card,
  Divider,
  Grid,
  Group,
  SegmentedControl,
  Stack,
  Tabs,
  Text,
  Title,
  UnstyledButton,
} from "@mantine/core";
import { ChevronRight, LayoutGrid, List, MessagesSquare, Play } from "lucide-react";
import { Fragment } from "react";
import type { DependenciesOf } from "react-obsidian";
import { injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { AgentDetail } from "@/rpc/types";
import { AgentFace } from "@/ui/common/components/AgentFace";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { Page } from "@/ui/common/components/Page";
import { Section } from "@/ui/common/components/Section";
import { SegmentLabel } from "@/ui/common/components/SegmentLabel";
import { CARD_BG, HAIRLINE } from "@/ui/common/surfaces";
import { ContextInstructions } from "@/ui/screens/context/ContextInstructions";
import { NotFoundScreen } from "@/ui/screens/error/not-found/NotFoundScreen";
import classes from "./AgentDetailScreen.module.css";
import type { AgentDetailVM } from "./AgentDetailViewModel";
import type { AgentSessionsVM } from "./AgentSessionsViewModel";
import { AgentSettings } from "./AgentSettings";
import { AgentWorkflow } from "./AgentWorkflow";
import { Dot } from "./Dot";
import { SessionsBoard } from "./SessionsBoard";
import { SessionsListTable } from "./SessionsListTable";
import { openStartRun } from "./StartRunForm";
import type { AgentView } from "./useAgentView";

/// The two peer views of an agent's sessions on Progress — selected via `?view=` (default Board).
const VIEW_OPTIONS = [
  { value: "board", label: <SegmentLabel icon={LayoutGrid} text="Board" /> },
  { value: "list", label: <SegmentLabel icon={List} text="List" /> },
];

type Props = DependenciesOf<ApplicationGraph, "useAgentDetailViewModel"> & {
  projectId: string;
  agentId: string;
};

export const AgentDetailScreen = injectComponent(InternalAgentDetailScreen, ApplicationGraph);

/// An agent's page, in the mock's layout — the project › Agents trail, the agent's name with a manual run,
/// then four tabs at one width: Overview (run counts and the newest runs), Progress (the Board/List over
/// its runs), Instructions (its instructions and workflow) and Settings (name, data, triggers, delete).
function InternalAgentDetailScreen(p: Props) {
  const vm = p.useAgentDetailViewModel(p.projectId, p.agentId);
  const { project, agent } = vm;
  if (vm.tab === null) {
    return <NotFoundScreen />;
  }
  if (!project || !agent) {
    return <NotLoaded loading={vm.loading} noun="Agent" />;
  }
  return (
    <Page
      actions={
        <Group gap="xs" wrap="nowrap">
          {vm.canChat && (
            <Button
              leftSection={<MessagesSquare size={14} />}
              onClick={() => vm.improveInChat(agent)}
              variant="default"
            >
              Improve in Chat
            </Button>
          )}
          <Button leftSection={<Play size={14} />} onClick={() => openStartRun(agent)}>
            Create manual run
          </Button>
        </Group>
      }
      crumbs={vm.crumbs}
      // The Board fills the page below the tabs, each column scrolling its own cards; the other tabs scroll the page.
      fill={vm.tab === "progress" && vm.view === "board"}
      icon={<AgentFace agentId={agent.id} name={agent.name} size={44} />}
      // part of the header, so the tabs sit as close under the title as the trail sits above it
      tabs={
        <Tabs color="sage.5" value={vm.tab}>
          {/* A phone keeps the tabs on one line: tighter tabs, and a sideways scroll should they still not fit. */}
          <Tabs.List className={classes.tabsList}>
            <Tabs.Tab
              fw={500}
              px={{ base: "xs", sm: "md" }}
              renderRoot={(props) => <Link href={vm.tabHrefs.overview} {...props} />}
              value="overview"
            >
              Overview
            </Tabs.Tab>
            <Tabs.Tab
              fw={500}
              px={{ base: "xs", sm: "md" }}
              renderRoot={(props) => <Link href={vm.tabHrefs.progress} {...props} />}
              value="progress"
            >
              Progress
            </Tabs.Tab>
            <Tabs.Tab
              fw={500}
              px={{ base: "xs", sm: "md" }}
              renderRoot={(props) => <Link href={vm.tabHrefs.instructions} {...props} />}
              value="instructions"
            >
              Instructions
            </Tabs.Tab>
            <Tabs.Tab
              fw={500}
              px={{ base: "xs", sm: "md" }}
              renderRoot={(props) => <Link href={vm.tabHrefs.settings} {...props} />}
              value="settings"
            >
              Settings
            </Tabs.Tab>
            {vm.tab === "progress" && (
              // Lifted into the row's own height, so the tabs line stays put when Progress shows it.
              <Box ml="auto" mt="-xs" visibleFrom="sm">
                <SegmentedControl data={VIEW_OPTIONS} onChange={vm.setView} size="sm" value={vm.view} />
              </Box>
            )}
          </Tabs.List>
        </Tabs>
      }
      title={agent.name}
    >
      {/* A phone has no room beside the tabs — the switch sits under them instead. */}
      {vm.tab === "progress" && (
        <Box hiddenFrom="sm">
          <SegmentedControl data={VIEW_OPTIONS} onChange={vm.setView} size="sm" value={vm.view} />
        </Box>
      )}
      {vm.tab === "overview" && <AgentOverview vm={vm} />}
      {vm.tab === "progress" && <AgentProgress agentId={agent.id} projectId={project.id} view={vm.view} />}
      {vm.tab === "instructions" && <AgentInstructions agent={agent} />}
      {vm.tab === "settings" && <AgentSettings agent={agent} isOwner={vm.isOwner} />}
    </Page>
  );
}

/// Overview — a count per run status in one hairline-split panel (each opens Progress), then the
/// newest runs.
function AgentOverview(p: { vm: AgentDetailVM }) {
  const { vm } = p;
  if (vm.runsFailed) {
    return (
      <Alert color="red" variant="light">
        Couldn't load this agent's runs.
      </Alert>
    );
  }
  return (
    <Stack gap="lg">
      {/* The panel's ground shows through 1px gaps as the hairlines between cells. A Card, which clips its content
          to its radius, so the square cells don't show at the rounded corners. */}
      <Card bg={HAIRLINE} padding={0} radius="sm" variant="surface">
        {/* Two a row on a phone, the odd last one full width so no empty cell shows; one row from sm. */}
        <Grid gap={1}>
          {vm.counts.map((tile, i) => (
            <Grid.Col key={tile.label} span={{ base: i === vm.counts.length - 1 ? 12 : 6, sm: "auto" }}>
              <Box
                bg={CARD_BG}
                c="var(--mantine-color-text)"
                component={Link}
                display="block"
                href={tile.href}
                px="lg"
                py="lg"
                td="none"
              >
                <Text fw={500} fz="h2" lh={1.2}>
                  {vm.runsLoading ? "–" : tile.value}
                </Text>
                <Group c="dimmed" justify="space-between" mt="xs" wrap="nowrap">
                  <Text fz="xs">{tile.label}</Text>
                  <ChevronRight size={14} />
                </Group>
              </Box>
            </Grid.Col>
          ))}
        </Grid>
      </Card>
      <RecentRuns vm={vm} />
    </Stack>
  );
}

/// The newest runs in one panel — a heading row with "View all", then a row per run.
function RecentRuns(p: { vm: AgentDetailVM }) {
  const { vm } = p;
  return (
    <Card padding={0} radius="sm" variant="surface">
      <Group justify="space-between" px="lg" py="lg">
        <Title fw={500} order={2} size="h4">
          Recent runs
        </Title>
        <Anchor
          c="var(--mantine-color-text)"
          component={Link}
          fw={500}
          href={vm.progressHref}
          size="sm"
          underline="hover"
        >
          <Group gap="xxs" wrap="nowrap">
            View all
            <ChevronRight size={16} />
          </Group>
        </Anchor>
      </Group>
      {!vm.runsLoading && vm.recentRuns.length === 0 && (
        <>
          <Divider color={HAIRLINE} />
          <Text c="dimmed" px="lg" py="lg" size="sm">
            No runs yet.
          </Text>
        </>
      )}
      {vm.recentRuns.map((run) => (
        <Fragment key={run.id}>
          <Divider color={HAIRLINE} />
          <UnstyledButton className={classes.runRow} component={Link} display="block" href={run.href} px="lg" py="lg">
            <Group gap="md" wrap="nowrap">
              <Dot color={run.color} />
              <Box flex={1} miw={0}>
                <Text fw={500} truncate>
                  {run.name}
                </Text>
                <Text c="dimmed" size="sm">
                  {run.when}
                </Text>
              </Box>
              <Badge color={run.color} radius="sm" size="md" tt="none" variant="light">
                {run.status}
              </Badge>
              <Box c="dimmed" lh={0}>
                <ChevronRight size={16} />
              </Box>
            </Group>
          </UnstyledButton>
        </Fragment>
      ))}
    </Card>
  );
}

/// Instructions — what the agent is told, then its configured workflow.
function AgentInstructions(p: { agent: AgentDetail }) {
  return (
    <Stack gap="xl">
      <Section title="Instructions">
        <ContextInstructions instructions={p.agent.instructions} />
      </Section>
      <Section title="Workflow">
        <AgentWorkflow detail={p.agent} />
      </Section>
    </Stack>
  );
}

type ProgressProps = DependenciesOf<ApplicationGraph, "useAgentSessionsViewModel"> & {
  projectId: string;
  agentId: string;
  view: AgentView;
};

const AgentProgress = injectComponent(InternalAgentProgress, ApplicationGraph);

/// Progress — the agent's runs as the Board or the List (switched from the tabs row).
function InternalAgentProgress(p: ProgressProps) {
  const vm = p.useAgentSessionsViewModel(p.projectId, p.agentId);
  return <SessionsPane view={p.view} vm={vm} />;
}

/// Board / List — the kanban board or the grouped session list. Steps always render, even with no
/// matching runs: the columns are how the process is read.
function SessionsPane(p: { vm: AgentSessionsVM; view: AgentView }) {
  const { vm } = p;
  if (vm.loading) {
    return (
      <Text c="dimmed" p="md" size="sm">
        Loading…
      </Text>
    );
  }
  return p.view === "list" ? <SessionsListTable vm={vm} /> : <SessionsBoard vm={vm} />;
}
