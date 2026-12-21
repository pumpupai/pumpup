import { Box, Divider, Flex, Group, Stack, Text, Title } from "@mantine/core";
import type { ReactNode } from "react";

/// One section of a settings page, as Tailwind UI's settings screens lay it out: a title and a line on what it
/// covers, then its rows, each under a hairline. `danger` titles it in red, for actions that cannot be undone.
export function SettingsSection(p: { title: string; description: string; danger?: boolean; children: ReactNode }) {
  return (
    <Stack gap={0}>
      <Title c={p.danger ? "red" : undefined} order={2} size="h5">
        {p.title}
      </Title>
      <Text c="dimmed" mb="lg" mt="xxs" size="sm">
        {p.description}
      </Text>
      {p.children}
    </Stack>
  );
}

/// One row of a section, under a hairline: its label in a fixed column on the left, its value beside it and, when
/// there is one, its action at the right; on a phone the label sits above.
export function SettingsRow(p: { label: string; action?: ReactNode; children: ReactNode }) {
  return (
    <>
      <Divider />
      <Flex direction={{ base: "column", sm: "row" }} gap={{ base: "xxs", sm: "lg" }} py="lg">
        <Text flex="0 0 auto" fw={500} size="sm" w={{ sm: 220 }}>
          {p.label}
        </Text>
        <Group align="flex-start" flex={1} gap="lg" justify="space-between" miw={0} wrap="nowrap">
          <Box flex={1} miw={0}>
            {p.children}
          </Box>
          {p.action}
        </Group>
      </Flex>
    </>
  );
}
