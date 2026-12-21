import { Group, type GroupProps } from "@mantine/core";
import type { ReactNode } from "react";
import classes from "./AgentSuggestion.module.css";

/// `attached`: joined to the bottom of the input box above it (no top border, square top corners); else set off below the control.
type Props = GroupProps & { children: ReactNode; attached: boolean };

/// The one visual treatment for "the agent suggests…" — a grey callout, for the per-field elicitation bids (the
/// approval recommendation sits in its own fold under the description). It renders below the field's control.
export function AgentSuggestion(p: Props) {
  const { children, attached, ...groupProps } = p;
  return (
    <Group
      align="center"
      bg="light-dark(var(--mantine-color-gray-0), var(--mantine-color-dark-6))"
      c="var(--mantine-color-text)"
      className={classes.root}
      gap="xs"
      mod={{ attached }}
      mt={attached ? undefined : "xs"}
      px="sm"
      py="xs"
      wrap="nowrap"
      {...groupProps}
    >
      {children}
    </Group>
  );
}
