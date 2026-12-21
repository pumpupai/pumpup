import { Paper, Text } from "@mantine/core";
import { MarkdownDocument } from "@/ui/common/components/MarkdownDocument";
import { SHEET_BG, SHEET_BORDER } from "@/ui/common/surfaces";

/// A Settings page's Instructions section — the project-wide or agent-wide brief, view-only on the same white sheet as
/// a request's description, a long one folded behind "Show more". Authoring is offloaded to the assistant; the UI
/// shows what the agents will read.
export function ContextInstructions(p: { instructions: string }) {
  return (
    <Paper bd={SHEET_BORDER} bg={SHEET_BG} p="md" radius="md">
      {p.instructions ? (
        <MarkdownDocument fold>{p.instructions}</MarkdownDocument>
      ) : (
        <Text c="dimmed" size="sm">
          No instructions yet.
        </Text>
      )}
    </Paper>
  );
}
