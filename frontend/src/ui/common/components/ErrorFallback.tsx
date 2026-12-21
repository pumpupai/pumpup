import { Button, Container, Group, Text, Title } from "@mantine/core";

/// Fallback for the app-level `AnalyticsErrorBoundary` — replaces a white-screen render crash.
export function ErrorFallback() {
  return (
    <Container py={80}>
      <Title fw={500} fz={38} ta="center">
        Something went wrong.
      </Title>
      <Text c="dimmed" maw={500} mb={48} mt="xl" mx="auto" size="lg" ta="center">
        An unexpected error occurred. Reloading the page usually fixes it; if it persists, let us know.
      </Text>
      <Group justify="center">
        <Button onClick={() => window.location.reload()} size="md" variant="subtle">
          Reload
        </Button>
      </Group>
    </Container>
  );
}
