import { Text } from "@mantine/core";
import type { ReactNode } from "react";

/// The quiet uppercase section header the session panes share (Progress / Metadata / History).
export function SectionHeader(p: { children: ReactNode }) {
  return (
    <Text c="dimmed" fw={600} size="xs" tt="uppercase">
      {p.children}
    </Text>
  );
}
