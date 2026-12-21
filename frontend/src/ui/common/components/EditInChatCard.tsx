import { Box, Button, Card, Group, Text } from "@mantine/core";
import { Sparkles } from "lucide-react";
import { Link } from "wouter";
import { routes } from "@/routes";

type Props = { projectId: string; edits: string; disabled: boolean };

/// Settings' lead card — what the project's Assistant edits, and the button that opens it (off for anyone but the owner).
export function EditInChatCard(p: Props) {
  return (
    <Card padding="lg" variant="surface">
      <Group gap="xl" justify="space-between" wrap="nowrap">
        <Box>
          <Text fw={600}>Edit with the Assistant</Text>
          <Text size="sm">{p.edits} are edited with the project's Assistant.</Text>
        </Box>
        <Button
          component={Link}
          disabled={p.disabled}
          flex="0 0 auto"
          href={routes.project(p.projectId)}
          leftSection={<Sparkles size={16} strokeWidth={1.5} />}
          variant="default"
        >
          Open Assistant
        </Button>
      </Group>
    </Card>
  );
}
