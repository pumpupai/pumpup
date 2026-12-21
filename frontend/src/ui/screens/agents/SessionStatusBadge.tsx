import { Badge, Box, Loader, type MantineSize, useMatches } from "@mantine/core";
import type { Status } from "@/rpc/types";
import classes from "./SessionStatusBadge.module.css";
import { statusColor, statusLabel } from "./sessionDisplay";

/// A session's status chip on the Board / List / session header. The two live states get motion —
/// RUNNING a spinner, WAITING a pinging dot + "Waiting for input" (blocked on a human); terminal
/// states keep the quiet dot badge. The `default` variant is the dot variant's shell without the
/// dot, so every arm reads as the same chip. (The Inbox row keeps its own static badge — everything
/// there is waiting.)
export function SessionStatusBadge(p: { status: Status }) {
  // A size down on phones, where the chip competes with the run name for the row.
  const size = useMatches<MantineSize>({ base: "xs", sm: "sm" });
  switch (p.status) {
    case "RUNNING":
      return (
        <Badge leftSection={<Loader color={statusColor(p.status)} size={10} />} size={size} tt="none" variant="default">
          {statusLabel(p.status)}
        </Badge>
      );
    case "WAITING":
      return (
        <Badge leftSection={<PingDot color={`${statusColor(p.status)}.6`} />} size={size} tt="none" variant="default">
          Waiting for input
        </Badge>
      );
    default:
      return (
        <Badge color={statusColor(p.status)} size={size} tt="none" variant="dot">
          {statusLabel(p.status)}
        </Badge>
      );
  }
}

/// The pinging attention dot — the "blocked on a human" motion, shared by the WAITING chip and the
/// session view's current-step bullet so the two surfaces can't drift.
export function PingDot(p: { color: string }) {
  return <Box bdrs="xl" bg={p.color} className={classes.ping} h={8} w={8} />;
}
