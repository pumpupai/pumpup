import { Stack, Text, Title } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import type { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { ProjectDetail } from "@/rpc/types";
import { CloudGraph } from "../CloudGraph";
import { ProjectSlackScope } from "../knock/KnockSlackScope";
import { ProjectSlackChannels } from "./ProjectSlackChannels";

type Props = DependenciesOf<ApplicationGraph, "useIsProjectOwner"> & { project: ProjectDetail };

export const ProjectSlackSection = injectComponent(InternalProjectSlackSection, CloudGraph);

/// The project's Slack channels on its Connections page — the owner picks them; everyone else is told who does.
function InternalProjectSlackSection(p: Props) {
  const isOwner = p.useIsProjectOwner(p.project.id);
  return (
    <Stack gap="sm">
      <Title order={3} size="h5">
        Slack
      </Title>
      <Text c="dimmed" size="sm">
        Get this project's approvals, questions and notifications in Slack.
      </Text>
      {isOwner ? (
        <ProjectSlackScope projectId={p.project.id}>
          <ProjectSlackChannels projectId={p.project.id} />
        </ProjectSlackScope>
      ) : (
        <Text c="dimmed" size="sm">
          The project owner picks this project's Slack channels.
        </Text>
      )}
    </Stack>
  );
}
