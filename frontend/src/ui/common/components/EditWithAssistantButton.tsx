import { Button } from "@mantine/core";
import { Sparkles } from "lucide-react";

/// "Edit with Assistant": the owner's button that opens the chat with a request started for this page or section.
export function EditWithAssistantButton(p: { onClick: () => void }) {
  return (
    <Button
      color="gray"
      flex="0 0 auto"
      leftSection={<Sparkles size={14} strokeWidth={1.5} />}
      onClick={p.onClick}
      size="xs"
      variant="default"
    >
      Edit with Assistant
    </Button>
  );
}
