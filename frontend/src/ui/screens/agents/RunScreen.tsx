import { Box } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { Page } from "@/ui/common/components/Page";
import classes from "./RunScreen.module.css";
import { SessionView } from "./SessionView";

type Props = DependenciesOf<ApplicationGraph, "useRunScreenViewModel"> & {
  projectId: string;
  agentId: string;
  runId: string;
};

export const RunScreen = injectComponent(InternalRunScreen, ApplicationGraph);

/// A run's full page — the project › run trail over the run detail (request, Output, Input, Working, progress and
/// history).
function InternalRunScreen(p: Props) {
  const vm = p.useRunScreenViewModel(p.projectId, p.agentId, p.runId);
  return (
    <Page crumbs={vm.crumbs} fill flush>
      <Box className={classes.detail} flex={1} mih={0}>
        <SessionView crumbs={vm.crumbs} key={p.runId} sessionId={p.runId} />
      </Box>
    </Page>
  );
}
