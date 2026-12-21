import { Button } from "@mantine/core";
import { Sparkles } from "lucide-react";

/// "Discuss with Assistant": opens the project's chat about what the surface shows. One look on every surface.
export function DiscussButton(p: { onClick: () => void }) {
  return (
    <Button
      color="gray"
      leftSection={<Sparkles size={14} strokeWidth={1.5} />}
      onClick={p.onClick}
      size="xs"
      variant="default"
    >
      Discuss with Assistant
    </Button>
  );
}
