import { Checkbox, Group, Stack, Text } from "@mantine/core";

/// A step's checklist template as unticked items — the Board hover hint and the Settings workflow cards.
export function ChecklistTemplate(p: { items: string[] }) {
  return (
    <Stack gap={6}>
      <Text c="dimmed" fw={600} size="xs" tt="uppercase">
        Checklist
      </Text>
      {p.items.map((label, i) => (
        // biome-ignore lint/suspicious/noArrayIndexKey: labels aren't unique — index is the item's identity, as in ChecklistItems
        <Group gap="xs" key={i} wrap="nowrap">
          <Checkbox.Indicator checked={false} radius={5} size="xs" />
          <Text size="xs">{label}</Text>
        </Group>
      ))}
    </Stack>
  );
}
