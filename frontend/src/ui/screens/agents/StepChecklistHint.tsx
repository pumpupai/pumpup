import { Box, HoverCard } from "@mantine/core";
import { ListChecks } from "lucide-react";
import { ChecklistTemplate } from "./ChecklistTemplate";

/// A small checklist glyph beside a step's name on the Board / List headers — hover shows the step's
/// checklist template. Renders nothing for a step without one.
export function StepChecklistHint(p: { items: string[] }) {
  if (p.items.length === 0) {
    return null;
  }
  return (
    <HoverCard openDelay={150} position="bottom-start" shadow="md" width={340} withArrow>
      <HoverCard.Target>
        <Box c="dimmed" flex="0 0 auto" lh={0}>
          <ListChecks size={14} />
        </Box>
      </HoverCard.Target>
      <HoverCard.Dropdown>
        <ChecklistTemplate items={p.items} />
      </HoverCard.Dropdown>
    </HoverCard>
  );
}
