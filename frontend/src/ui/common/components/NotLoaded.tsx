import { Text } from "@mantine/core";
import { Page } from "./Page";

/// What a detail page shows without its record — still loading, or no such `noun` ("Project", "Agent").
export function NotLoaded(p: { noun: string; loading: boolean }) {
  return (
    <Page>
      <Text c="dimmed" size="sm">
        {p.loading ? "Loading…" : `${p.noun} not found.`}
      </Text>
    </Page>
  );
}
