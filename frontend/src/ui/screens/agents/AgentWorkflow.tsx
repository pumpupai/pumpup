import { Badge, Group, Paper, Stack, Text, Typography } from "@mantine/core";
import Markdown from "react-markdown";
import * as R from "remeda";
import type { AgentDetail, Step, StepGroup } from "@/rpc/types";
import classes from "@/ui/common/components/Markdown.module.css";
import { ChecklistTemplate } from "./ChecklistTemplate";
import { StepGroupIcon } from "./StepGroupIcon";
import { actorLabel, stepDisplay } from "./sessionDisplay";

/// What one step card shows — computed up front so the view only renders.
type StepCard = {
  id: string;
  group: StepGroup;
  label: string;
  owner: string;
  /// "Next: A, B", or "End" for a terminal step.
  next: string;
  instructions: string;
  checklist: string[];
};

/// Settings › Workflow — one read-only card per step, in declared order; the agent edits them.
export function AgentWorkflow(p: { detail: AgentDetail }) {
  const steps = p.detail.steps.steps;
  const cards = R.map(steps, (s) => mkStepCard(steps, s));
  return (
    <Stack gap="sm">
      {cards.map((card) => (
        <Paper key={card.id} p="lg" variant="surface">
          <Stack gap="sm">
            <Group gap="xs" wrap="nowrap">
              <StepGroupIcon group={card.group} />
              <Text fw={600}>{card.label}</Text>
              <Badge color="gray" size="sm" tt="none" variant="light">
                {card.owner}
              </Badge>
            </Group>
            <Text c="dimmed" size="sm">
              {card.next}
            </Text>
            {card.instructions ? (
              <Typography className={classes.markdown}>
                <Markdown>{card.instructions}</Markdown>
              </Typography>
            ) : (
              <Text c="dimmed" size="sm">
                No step instructions
              </Text>
            )}
            {!R.isEmpty(card.checklist) && <ChecklistTemplate items={card.checklist} />}
          </Stack>
        </Paper>
      ))}
    </Stack>
  );
}

/// One step → its card, resolving exit ids to step labels.
function mkStepCard(steps: Step[], s: Step): StepCard {
  const exits = R.pipe(
    s.exitIds,
    R.map((id) => stepDisplay(steps, id).label),
  );
  return {
    id: s.id,
    group: s.group,
    label: s.label,
    owner: actorLabel(s.owner),
    next: R.isEmpty(exits) ? "End" : `Next: ${exits.join(", ")}`,
    instructions: s.instructions,
    checklist: s.checklist,
  };
}
