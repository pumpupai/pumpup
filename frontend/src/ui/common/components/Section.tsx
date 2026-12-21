import { Stack, Text, Title } from "@mantine/core";
import type { ReactNode } from "react";

/// One titled section of a Settings page — a second-level heading under the page's trail, with an optional line
/// saying what the section is.
export function Section(p: { title: string; description?: string; children: ReactNode }) {
  return (
    <Stack gap="sm">
      <Stack gap="xxs">
        <Title order={2} size="h5">
          {p.title}
        </Title>
        {p.description && (
          <Text c="dimmed" size="sm">
            {p.description}
          </Text>
        )}
      </Stack>
      {p.children}
    </Stack>
  );
}
