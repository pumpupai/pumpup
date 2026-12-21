import {
  Badge,
  Button,
  Card,
  EmptyState,
  Flex,
  Group,
  HoverCard,
  type MantineSpacing,
  Stack,
  Text,
  Title,
} from "@mantine/core";
import { Bot, ChevronRight, ClipboardList, Clock, type LucideIcon, ScrollText, Webhook } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { AgentFace } from "@/ui/common/components/AgentFace";
import { EditWithAssistantButton } from "@/ui/common/components/EditWithAssistantButton";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { ChecklistTemplate } from "@/ui/screens/agents/ChecklistTemplate";
import { StepGroupIcon } from "@/ui/screens/agents/StepGroupIcon";
import classes from "./PlaybookScreen.module.css";
import type { PlaybookAgent, PlaybookStep, PlaybookTrigger } from "./PlaybookViewModel";

const TRIGGER_ICONS: Record<PlaybookTrigger["kind"], LucideIcon> = {
  schedule: Clock,
  webhook: Webhook,
  form: ClipboardList,
};

/// The page's quiet tags (a trigger, a step): grey, sentence case, a shade on hover when they link.
const TAG = {
  className: classes.badge,
  color: "gray",
  fw: 500,
  radius: "sm",
  size: "lg",
  tt: "none",
  variant: "light",
} as const;

type Props = DependenciesOf<ApplicationGraph, "usePlaybookViewModel"> & { projectId: string };

export const PlaybookScreen = injectComponent(InternalPlaybookScreen, ApplicationGraph);

/// The project's agents: what the project does with a link to the instructions all its agents share, then a card per
/// agent.
function InternalPlaybookScreen(p: Props) {
  const vm = p.usePlaybookViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page
      actions={vm.canChat && <EditWithAssistantButton onClick={vm.editPlaybook} />}
      size={PAGE_WIDTH}
      subtitle={
        <Text c="dimmed" lh="md">
          The work your agents do. They improve over time as you use them.
        </Text>
      }
      title="Agents"
    >
      <Stack gap="sm">
        {/* The project itself, with no face or name as it is not an agent: what it does, and the instructions every agent
        reads. */}
        <Card padding="lg" radius="md" variant="surface">
          <Stack align="flex-start" gap="md">
            <Text lh="md">{vm.description}</Text>
            <Button
              color="gray"
              component={Link}
              href={vm.sharedInstructionsHref}
              leftSection={<ScrollText size={14} strokeWidth={1.5} />}
              size="xs"
              variant="default"
            >
              Instructions shared by all agents
            </Button>
          </Stack>
        </Card>
        {vm.noAgents && <AgentsEmpty />}
        {vm.agents.map((agent) => (
          <AgentCard agent={agent} key={agent.key} />
        ))}
      </Stack>
    </Page>
  );
}

/// The project with no agents, in a card the width of the agent cards: where agents come from, so it reads as a next step.
function AgentsEmpty() {
  return (
    <Card padding="xl" radius="md" variant="surface">
      <EmptyState
        description="Ask the assistant in the chat to add an agent for the work you want done."
        icon={<Bot />}
        size="sm"
        title="No agents yet"
      />
    </Card>
  );
}

/// One agent: its face, its name, how its runs start as small badges (a form's opens its fill page), what it does, its
/// workflow's steps, and a footer link to the agent's own page, with its full instructions and runs.
function AgentCard(p: { agent: PlaybookAgent }) {
  const { agent } = p;
  return (
    <Card padding="lg" radius="md" variant="surface">
      {/* After ui.mantine.dev's BadgeCard: a header (face, name, how it starts), then sections across the card's full
      width, each under a border: what it does, then its workflow. Function calls, as `cardFooterLink`, so Card sees
      each section. */}
      <Group align="center" gap="md" wrap="nowrap">
        <AgentFace agentId={agent.key} name={agent.name} size={48} />
        <Stack gap="xs" miw={0}>
          <Title order={5}>{agent.name}</Title>
          {agent.triggers.length > 0 && (
            <Group gap="xs">
              <Text c="dimmed" size="xs">
                Triggered by
              </Text>
              {agent.triggers.map((trigger) => (
                <TriggerBadge key={trigger.key} trigger={trigger} />
              ))}
            </Group>
          )}
        </Stack>
      </Group>
      {cardSection(
        "lg",
        "Description",
        <Text c="dimmed" lh="md" size="sm">
          {agent.description}
        </Text>,
      )}
      {cardSection(0, "Workflow", <StepsRow steps={agent.steps} />)}
      {cardFooterLink(agent.detailHref, "Full instructions and runs")}
    </Card>
  );
}

/// One titled section across the card's full width, under a border; `mt` is the gap above it, none when it follows
/// another section, as the two share a border.
function cardSection(mt: MantineSpacing, title: string, children: ReactNode) {
  return (
    <Card.Section mt={mt} px="lg" py="md" withBorder>
      <Stack gap="sm">
        <Text fw={500} size="sm">
          {title}
        </Text>
        {children}
      </Stack>
    </Card.Section>
  );
}

/// The agent's steps in order, as quiet tags with their group's glyph and a small arrow between them; wraps on a narrow
/// card, each arrow staying with the tag after it, a little apart line to line.
function StepsRow(p: { steps: PlaybookStep[] }) {
  return (
    <Flex align="center" columnGap="xxs" rowGap="xs" wrap="wrap">
      {p.steps.map((step, i) => (
        <Group gap="xxs" key={step.id} wrap="nowrap">
          {i > 0 && (
            <Text c="dimmed" lh={0}>
              <ChevronRight size={12} />
            </Text>
          )}
          <StepTag step={step} />
        </Group>
      ))}
    </Flex>
  );
}

/// One step as a quiet tag with its run count, linking to its column on the agent's Board; hovering it shows the step's checklist, when it
/// has one.
function StepTag(p: { step: PlaybookStep }) {
  const { step } = p;
  return (
    <HoverCard disabled={step.checklist.length === 0} openDelay={150} position="bottom-start" shadow="md" width={340}>
      <HoverCard.Target>
        <Badge
          {...TAG}
          leftSection={<StepGroupIcon group={step.group} />}
          renderRoot={(props) => <Link {...props} href={step.href} />}
        >
          {step.label}
          <Text c="dimmed" component="span" fw={500} inherit ml="xs">
            {step.runs}
          </Text>
        </Badge>
      </HoverCard.Target>
      <HoverCard.Dropdown>
        <ChecklistTemplate items={step.checklist} />
      </HoverCard.Dropdown>
    </HoverCard>
  );
}

/// A card's footer row, right under its last section, the whole of it a link: what it opens is for digging in, so
/// it stays quiet. Called as a function, not rendered as a component: Card draws a section's border only for a
/// `Card.Section` that is its direct child.
function cardFooterLink(href: string, label: string) {
  return (
    <Card.Section className={classes.footer} component={Link} href={href} px="lg" py="xs" td="none" withBorder>
      <Group justify="space-between" wrap="nowrap">
        <Text inherit size="xs">
          {label}
        </Text>
        <ChevronRight size={14} />
      </Group>
    </Card.Section>
  );
}

/// A trigger as a quiet badge with its icon; a form's badge is a link to its fill page.
function TriggerBadge(p: { trigger: PlaybookTrigger }) {
  const { trigger } = p;
  const Icon = TRIGGER_ICONS[trigger.kind];
  return (
    <Badge
      {...TAG}
      leftSection={<Icon size={12} strokeWidth={1.75} />}
      renderRoot={(props) => (trigger.href ? <Link {...props} href={trigger.href} /> : <div {...props} />)}
    >
      {trigger.label}
    </Badge>
  );
}
