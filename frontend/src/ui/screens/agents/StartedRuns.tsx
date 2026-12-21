import { Button, Paper, Stack, Text } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { RunDetail } from "@/rpc/types";
import { SectionHeader } from "./SectionHeader";
import { SessionRow } from "./SessionRow";

type Props = DependenciesOf<ApplicationGraph, "useStartedRunsViewModel"> & {
  run: RunDetail;
};

export const StartedRuns = injectComponent(InternalStartedRuns, ApplicationGraph);

/// The run page's "Started runs" section — its total, the count line over the runs this run started, each
/// opening its own page. Absent when the run started none.
function InternalStartedRuns(p: Props) {
  const vm = p.useStartedRunsViewModel(p.run);
  if (vm.count === 0) {
    return null;
  }
  return (
    <Stack gap="sm">
      <SectionHeader>{vm.title}</SectionHeader>
      <Text c="dimmed" size="sm">
        {vm.summary}
      </Text>
      <Paper radius="md" variant="surface">
        {vm.rows.map((row) => (
          <SessionRow key={row.session.id} {...row} />
        ))}
      </Paper>
      {vm.showAllLabel && (
        <Button onClick={vm.showAll} size="xs" variant="subtle">
          {vm.showAllLabel}
        </Button>
      )}
    </Stack>
  );
}
