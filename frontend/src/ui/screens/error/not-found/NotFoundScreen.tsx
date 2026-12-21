import { Button, Container, Group, Text, Title } from "@mantine/core";
import { Link } from "wouter";

export function NotFoundScreen() {
  return (
    <Container py={80}>
      <Text
        c="light-dark(var(--mantine-color-gray-2), var(--mantine-color-dark-4))"
        fw={500}
        fz={38}
        lh={1}
        mb={48}
        ta="center"
      >
        404
      </Text>
      <Title fw={500} fz={38} ta="center">
        You have found a secret place.
      </Title>
      <Text c="dimmed" maw={500} mb={48} mt="xl" mx="auto" size="lg" ta="center">
        Unfortunately, this is only a 404 page. You may have mistyped the address, or the page has been moved to another
        URL.
      </Text>
      <Group justify="center">
        <Button component={Link} href="/" size="md" variant="subtle">
          Take me back to home page
        </Button>
      </Group>
    </Container>
  );
}
