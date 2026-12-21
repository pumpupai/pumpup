import { Card, Group, Stack, Text, ThemeIcon } from "@mantine/core";
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";

/// The icon tile's size; the header row is at least as tall, so its title stays centred against the tile.
const TILE = 36;

/// Every trigger card's layout: an icon tile, and beside it a header row (the name and the agent it starts, the
/// control at the right) over the body (a description, a link, settings).
export function TriggerCard(p: {
  icon: LucideIcon;
  title: ReactNode;
  note?: string;
  right?: ReactNode;
  children?: ReactNode;
}) {
  const { icon: Icon } = p;
  return (
    <Card padding="md" radius="md" variant="surface">
      <Group align="flex-start" gap="sm" wrap="nowrap">
        <ThemeIcon bg="var(--pu-ground)" c="dimmed" radius="md" size={TILE}>
          <Icon size={18} strokeWidth={1.5} />
        </ThemeIcon>
        <Stack flex={1} gap="sm" miw={0}>
          <Group gap="sm" justify="space-between" mih={TILE} wrap="nowrap">
            <Stack gap={0} miw={0}>
              <Text fw={500} size="sm" truncate>
                {p.title}
              </Text>
              {p.note && (
                <Text c="dimmed" size="xs">
                  {p.note}
                </Text>
              )}
            </Stack>
            {p.right}
          </Group>
          {p.children}
        </Stack>
      </Group>
    </Card>
  );
}
