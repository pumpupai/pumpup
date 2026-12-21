import { Checkbox, Group, Stack, Text } from "@mantine/core";
import type { RunChecklistItem } from "@/rpc/types";
import classes from "./SessionChecklist.module.css";

/// The item rows of one step's checklist — tick state and label.
/// Rendered inside the run detail's visit cards; read-only — the agent works them.
export function ChecklistItems(p: { stepId: string; items: RunChecklistItem[] }) {
  return (
    <Stack gap={6}>
      {p.items.map((item, i) => (
        // biome-ignore lint/suspicious/noArrayIndexKey: (stepId, index) IS the item's identity — the BE addresses ticks by index and snapshots never reorder
        <Group gap="xs" key={`${p.stepId}-${i}`} wrap="nowrap">
          <Checkbox.Indicator checked={item.checked} className={classes.tick} radius={5} size="xs" />
          <Text flex={1} size="sm">
            {item.label}
          </Text>
        </Group>
      ))}
    </Stack>
  );
}
