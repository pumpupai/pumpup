import { Card, Group, Stack, Text, UnstyledButton } from "@mantine/core";
import { relative } from "@/ui/common/time";
import classes from "./SessionCard.module.css";
import { SessionStatusBadge } from "./SessionStatusBadge";
import { type SessionSummary, sessionTime } from "./sessionDisplay";

/// One session as a board card — the session name, the status chip, and the relative
/// waiting/created time. Clicking anywhere opens the run's page.
export function SessionCard(p: { card: SessionSummary; onOpen: (sessionId: string) => void }) {
  const { card } = p;
  const when = relative(sessionTime(card));
  return (
    <UnstyledButton display="block" onClick={() => p.onOpen(card.id)} ta="left" w="100%">
      <Card padding="sm" radius="sm" variant="surface">
        <Stack gap="xs">
          <Text className={classes.name} fw={500} lineClamp={3} size="xs">
            {card.name}
          </Text>
          <Group gap="xs" justify="space-between" wrap="nowrap">
            <SessionStatusBadge status={card.status} />
            {when && (
              <Text c="dimmed" size="xs">
                {when}
              </Text>
            )}
          </Group>
        </Stack>
      </Card>
    </UnstyledButton>
  );
}
