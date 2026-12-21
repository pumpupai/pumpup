import { Box, Card, Group, Loader, Paper, SimpleGrid, Stack, Text, ThemeIcon, Title } from "@mantine/core";
import { Sparkles } from "lucide-react";
import { ProjectIcon } from "@/ui/common/components/ProjectIcon";
import type { SkillCard } from "./NewProjectViewModel";

/// The enabled Pump Up skills as a grid of cards, each a button that builds a project with it; nothing when there are none.
export function SkillCards(p: { cards: SkillCard[]; disabled: boolean }) {
  if (p.cards.length === 0) {
    return null;
  }
  return (
    <Paper bg="var(--pu-ground)" p="md" radius="lg">
      <Stack gap="md">
        <Group gap="xs">
          <Sparkles size={16} />
          <Title order={5}>Start from a skill</Title>
        </Group>
        <SimpleGrid cols={{ base: 1, sm: 2, md: 3 }} spacing="sm">
          {p.cards.map((card) => (
            <SkillCardItem card={card} disabled={p.disabled} key={card.key} />
          ))}
        </SimpleGrid>
      </Stack>
    </Paper>
  );
}

/// One skill, the whole card a button: its team's icon (a spinner while its project is made), name and summary.
function SkillCardItem(p: { card: SkillCard; disabled: boolean }) {
  const { card } = p;
  return (
    <Card
      aria-busy={card.starting}
      component="button"
      disabled={p.disabled}
      h="100%"
      onClick={card.onUse}
      padding="md"
      radius="md"
      ta="left"
      variant="link"
    >
      <Stack flex={1} gap="sm">
        <ThemeIcon bg="var(--pu-ground)" c="var(--mantine-color-text)" radius="md" size="lg">
          {card.starting ? <Loader size={16} /> : <ProjectIcon icon={card.icon} size={20} />}
        </ThemeIcon>
        <Box miw={0}>
          <Text fw={600} lineClamp={1}>
            {card.name}
          </Text>
        </Box>
        <Text c="dimmed" lineClamp={4} size="sm">
          {card.summary}
        </Text>
      </Stack>
    </Card>
  );
}
