import { Badge } from "@mantine/core";
import type { ReactNode } from "react";

/// A quiet count beside a title — a page's waiting count, a section's total. Scheme-aware (`--pu-count-*`).
export function CountBadge(p: { children: ReactNode }) {
  return (
    <Badge bg="var(--pu-count-bg)" c="var(--pu-count-ink)" flex="0 0 auto" size="md" tt="none">
      {p.children}
    </Badge>
  );
}
