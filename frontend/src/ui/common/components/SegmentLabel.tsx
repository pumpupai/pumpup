import { Box, Center } from "@mantine/core";
import type { LucideIcon } from "lucide-react";

/// One segmented-control label: a small leading icon beside its text.
export function SegmentLabel(p: { icon: LucideIcon; text: string }) {
  const { icon: Icon, text } = p;
  return (
    <Center component="span">
      <Icon size={14} />
      <Box component="span" ml="xxs">
        {text}
      </Box>
    </Center>
  );
}
