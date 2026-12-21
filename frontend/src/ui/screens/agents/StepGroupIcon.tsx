import { Box } from "@mantine/core";
import type { ReactNode } from "react";
import { assertNever } from "@/common/utils";
import type { StepGroup } from "@/rpc/types";
import { groupColor } from "./sessionDisplay";

/// Linear-style step-group glyph — the shape encodes the board group (open circle = READY, pie-fill
/// = IN_PROGRESS, check disc = COMPLETE, cross disc = FAILED), in the group's colour.
export function StepGroupIcon(p: { group: StepGroup }) {
  const fill = `var(--mantine-color-${groupColor(p.group)}-6)`;
  switch (p.group) {
    case "READY":
      return (
        <Glyph>
          <circle cx="7" cy="7" fill="none" r="5.25" stroke={fill} strokeWidth="1.5" />
        </Glyph>
      );
    case "IN_PROGRESS":
      return (
        <Glyph>
          <circle cx="7" cy="7" fill="none" r="5.25" stroke={fill} strokeWidth="1.5" />
          <path d="M7 4 A3 3 0 0 1 7 10 Z" fill={fill} />
        </Glyph>
      );
    case "COMPLETE":
      return (
        <Glyph>
          <circle cx="7" cy="7" fill={fill} r="6" />
          <path
            d="M4.4 7.3l1.8 1.8 3.4-3.8"
            fill="none"
            stroke="white"
            strokeLinecap="round"
            strokeLinejoin="round"
            strokeWidth="1.6"
          />
        </Glyph>
      );
    case "FAILED":
      return (
        <Glyph>
          <circle cx="7" cy="7" fill={fill} r="6" />
          <path d="M5 5l4 4M9 5l-4 4" stroke="white" strokeLinecap="round" strokeWidth="1.6" />
        </Glyph>
      );
    default:
      return assertNever(p.group);
  }
}

/// The shared 14px svg frame the glyph arms render into.
function Glyph(p: { children: ReactNode }) {
  return (
    <Box component="svg" flex="0 0 auto" h={14} viewBox="0 0 14 14" w={14}>
      {p.children}
    </Box>
  );
}
