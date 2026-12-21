import { Stack } from "@mantine/core";
import { platformUI } from "@platform/ui";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { ProjectMcpConnections } from "./ProjectMcpConnections";

const { ProjectSlackSection } = platformUI;

type Props = DependenciesOf<ApplicationGraph, "useProjectConnectionsViewModel"> & { projectId: string };

export const ProjectConnectionsScreen = injectComponent(InternalProjectConnectionsScreen, ApplicationGraph);

/// The project's Connections — the MCP connections its agents can use, then the Slack channels its requests post to.
function InternalProjectConnectionsScreen(p: Props) {
  const vm = p.useProjectConnectionsViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page size={PAGE_WIDTH} title="Connections">
      <Stack gap="xl">
        <ProjectMcpConnections project={vm.project} />
        <ProjectSlackSection project={vm.project} />
      </Stack>
    </Page>
  );
}
