import { Box, Card, Group, type MantineSpacing, Table, Text, useMatches } from "@mantine/core";
import { useSet } from "@mantine/hooks";
import clsx from "clsx";
import { ChevronDown, ChevronRight } from "lucide-react";
import { type CSSProperties, Fragment } from "react";
import { relative } from "@/ui/common/time";
import type { AgentSessionsVM } from "./AgentSessionsViewModel";
import { SessionStatusBadge } from "./SessionStatusBadge";
import classes from "./SessionsList.module.css";
import { StepChecklistHint } from "./StepChecklistHint";
import { StepGroupIcon } from "./StepGroupIcon";
import { groupRule, type SessionSummary, type StepColumn, sessionTime } from "./sessionDisplay";

/// A row's hover — the paper page tone over the card.
const ROW_HOVER = "light-dark(var(--mantine-color-paper-1), var(--mantine-color-dark-5))";

/// Linear-style session list — sessions grouped by step (one group per declared step, terminal
/// included). Each group has a collapsible header; rows show the step glyph beside the run name,
/// status, and the waiting/created time. A row opens the run's page.
export function SessionsListTable(p: { vm: AgentSessionsVM }) {
  const { vm } = p;
  const collapsed = useSet<string>();
  // Mantine's useSet has no toggle; membership flip is the one-liner.
  const toggle = (id: string) => (collapsed.has(id) ? collapsed.delete(id) : collapsed.add(id));
  // Tighter cells on phones, where the fixed columns squeeze the run name.
  const spacing = useMatches<MantineSpacing>({ base: "xs", sm: "md" });

  return (
    <Card padding={0} radius="sm" variant="surface">
      <Table
        highlightOnHover
        highlightOnHoverColor={ROW_HOVER}
        horizontalSpacing={spacing}
        layout="fixed"
        verticalSpacing="sm"
      >
        <Table.Thead>
          <Table.Tr>
            <Table.Th fw={500} fz="xs">
              Run
            </Table.Th>
            {/* Narrow fixed columns on phones so the run name keeps most of the width. */}
            <Table.Th fw={500} fz="xs" w={{ base: 124, sm: 150 }}>
              Status
            </Table.Th>
            <Table.Th fw={500} fz="xs" w={{ base: 84, sm: 150 }}>
              Last activity
            </Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {vm.columns.map((group) => {
            const open = !collapsed.has(group.id);
            return (
              <Fragment key={group.id}>
                <Table.Tr className={clsx(classes.clickRow, classes.groupRow)} onClick={() => toggle(group.id)}>
                  <Table.Td bd={0} colSpan={3} p={0}>
                    <Box
                      className={classes.groupBand}
                      px="md"
                      py="sm"
                      style={{ "--group-color": groupRule(group.group) } as CSSProperties}
                    >
                      <Group gap="xxs" wrap="nowrap">
                        {open ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                        <StepGroupIcon group={group.group} />
                        <Text fw={600} size="sm">
                          {group.name}
                        </Text>
                        <Text c="dimmed" size="sm">
                          {group.cards.length}
                        </Text>
                        <StepChecklistHint items={group.checklist} />
                      </Group>
                    </Box>
                  </Table.Td>
                </Table.Tr>
                {open &&
                  group.cards.map((card) => (
                    <SessionListRow card={card} key={card.id} onOpen={vm.openSession} step={group} />
                  ))}
              </Fragment>
            );
          })}
        </Table.Tbody>
      </Table>
    </Card>
  );
}

/// One run as a table row — clickable, opening its modal. The step glyph comes off the row's
/// group (group == declared step, so no per-row resolution needed).
function SessionListRow(p: { card: SessionSummary; step: StepColumn; onOpen: (id: string) => void }) {
  const { card, step } = p;
  return (
    <Table.Tr className={classes.clickRow} onClick={() => p.onOpen(card.id)}>
      <Table.Td>
        <Group gap="xs" miw={0} pl="lg" wrap="nowrap">
          <StepGroupIcon group={step.group} />
          <Text size="sm" truncate>
            {card.name}
          </Text>
        </Group>
      </Table.Td>
      <Table.Td>
        <SessionStatusBadge status={card.status} />
      </Table.Td>
      <Table.Td>
        <Text c="dimmed" size="xs">
          {relative(sessionTime(card))}
        </Text>
      </Table.Td>
    </Table.Tr>
  );
}
