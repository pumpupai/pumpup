import { Box, Center, Group, Text, UnstyledButton } from "@mantine/core";
import clsx from "clsx";
import { relative } from "@/ui/common/time";
import { Dot } from "./Dot";
import classes from "./SessionRow.module.css";
import { SessionStatusBadge } from "./SessionStatusBadge";
import { type SessionSummary, sessionTime, statusColor } from "./sessionDisplay";

/// The dot's slot: as tall as the title's first line, so the dot centres on it, and as wide as the dot.
const DOT_SLOT_H = 18;
const DOT_SLOT_W = 8;

type Props = {
  session: SessionSummary;
  /// Show the run's status chip — for lists that mix statuses (a run's started runs); the Inbox is all waiting.
  showStatus?: boolean;
  viewing: boolean;
  onView: () => void;
};

/// One inbox row: a session — a waiting dot on the left when it needs a human (empty slot otherwise, keeping rows
/// aligned), its name, and the relative waiting/created time on the right.
export function SessionRow(p: Props) {
  const { session } = p;
  return (
    <Box className={clsx(classes.row, p.viewing && classes.rowViewing)}>
      <Group
        align="flex-start"
        component={UnstyledButton}
        gap="sm"
        onClick={p.onView}
        px="md"
        py="sm"
        ta="left"
        w="100%"
        wrap="nowrap"
      >
        <Center h={DOT_SLOT_H} w={DOT_SLOT_W}>
          {session.status === "WAITING" && <Dot color={statusColor("WAITING")} />}
        </Center>
        {/* The name says what the row asks for — two lines of it, no markdown preview under it. */}
        <Text flex={1} fw={500} lineClamp={2} miw={0} size="xs">
          {session.name}
        </Text>
        {p.showStatus && <SessionStatusBadge status={session.status} />}
        <Text c="dimmed" size="xs">
          {relative(sessionTime(session))}
        </Text>
      </Group>
    </Box>
  );
}
