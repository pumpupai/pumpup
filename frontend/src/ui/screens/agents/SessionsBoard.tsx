import { Divider, Flex, Group, ScrollArea, Stack, Text } from "@mantine/core";
import { useScroller } from "@mantine/hooks";
import { useEffect, useRef } from "react";
import type { AgentSessionsVM } from "./AgentSessionsViewModel";
import { SessionCard } from "./SessionCard";
import classes from "./SessionsBoard.module.css";
import { StepChecklistHint } from "./StepChecklistHint";
import { StepGroupIcon } from "./StepGroupIcon";
import { groupRule } from "./sessionDisplay";

/// Kanban over an agent's sessions — one column per declared step, sharing the page's width (scrolling
/// sideways only when there are too many to fit), each the board's full height and scrolling its own cards
/// when they overflow. A card opens the run's page.
/// Click-drag pans the board sideways; a real drag swallows the click that would otherwise open a card.
export function SessionsBoard(p: { vm: AgentSessionsVM }) {
  const { vm } = p;
  const scroller = useScroller();
  const focused = useRef<HTMLDivElement>(null);
  // The asked-for column into view once the columns exist; a column already in view stays put.
  // biome-ignore lint/correctness/useExhaustiveDependencies: re-run when the columns first render
  useEffect(() => {
    focused.current?.scrollIntoView({ block: "nearest", inline: "center" });
  }, [vm.focusStepId, vm.columns.length]);
  return (
    <Flex className={classes.board} flex={1} gap="sm" mih={0} pb="xxs" ref={scroller.ref} {...scroller.dragHandlers}>
      {vm.columns.map((col) => (
        <Stack
          className={classes.column}
          flex="1 1 0"
          gap={0}
          key={col.id}
          mih={240}
          miw={260}
          mod={{ focused: col.focused }}
          ref={col.focused ? focused : undefined}
        >
          <Divider color={groupRule(col.group)} size={3} />
          <Group gap="xs" justify="space-between" p="sm" wrap="nowrap">
            <Group gap="xs" miw={0} wrap="nowrap">
              <StepGroupIcon group={col.group} />
              <Text fw={600} size="sm" truncate>
                {col.name}
              </Text>
              <StepChecklistHint items={col.checklist} />
            </Group>
            <Text c="dimmed" size="sm">
              {col.cards.length}
            </Text>
          </Group>
          <ScrollArea flex={1} mih={0} offsetScrollbars="y">
            <Stack gap="xs" pb="sm" px="sm">
              {col.cards.map((card) => (
                <SessionCard card={card} key={card.id} onOpen={vm.openSession} />
              ))}
            </Stack>
          </ScrollArea>
        </Stack>
      ))}
    </Flex>
  );
}
