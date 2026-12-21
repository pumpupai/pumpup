import { Button, Group, Stack, Text, TextInput } from "@mantine/core";
import { Trash2 } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { EditInChatCard } from "@/ui/common/components/EditInChatCard";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { SettingsRow, SettingsSection } from "@/ui/common/components/SettingsSection";
import { ContextData } from "@/ui/screens/context/ContextData";
import { ContextInstructions } from "@/ui/screens/context/ContextInstructions";
import { ProjectMembers } from "./ProjectMembers";

type Props = DependenciesOf<ApplicationGraph, "useProjectSettingsViewModel"> & { projectId: string };

export const ProjectSettingsScreen = injectComponent(InternalProjectSettingsScreen, ApplicationGraph);

/// The project's Settings — the edit-in-chat card, then titled sections of rows under hairlines (label, value, action):
/// General (name, team), the shared agent context (instructions, data) and the Danger zone (delete), the last for the
/// owner only.
function InternalProjectSettingsScreen(p: Props) {
  const vm = p.useProjectSettingsViewModel(p.projectId);
  const { project, form } = vm;
  if (!project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page size={PAGE_WIDTH} title="Settings">
      <Stack gap="xl">
        <EditInChatCard disabled={!vm.isOwner} edits="Instructions, metadata and connections" projectId={project.id} />
        <SettingsSection description="What the project is called and who works in it." title="General">
          <SettingsRow label="Name">
            <form noValidate onSubmit={vm.onSubmit}>
              <Group gap="xs" wrap="nowrap">
                <TextInput
                  aria-label="Project name"
                  flex={1}
                  key={form.key("name")}
                  readOnly={!vm.isOwner}
                  {...form.getInputProps("name")}
                />
                {vm.isOwner && (
                  <Button disabled={!vm.dirty} loading={vm.saving} type="submit" variant="default">
                    Save
                  </Button>
                )}
              </Group>
            </form>
          </SettingsRow>
          <SettingsRow label="Team">
            <ProjectMembers project={project} />
          </SettingsRow>
        </SettingsSection>
        <SettingsSection
          description="What every agent in this project reads before it starts work."
          title="Shared agent context"
        >
          <SettingsRow label="Instructions">
            <ContextInstructions instructions={project.instructions} />
          </SettingsRow>
          <SettingsRow label="Data">
            <ContextData owner={{ kind: "project", value: project }} />
          </SettingsRow>
        </SettingsSection>
        {vm.isOwner && (
          <SettingsSection danger description="Actions that cannot be undone." title="Danger zone">
            <SettingsRow
              action={
                <Button
                  color="red"
                  flex="0 0 auto"
                  leftSection={<Trash2 size={16} strokeWidth={1.5} />}
                  loading={vm.deleting}
                  onClick={vm.confirmDelete}
                  variant="outline"
                >
                  Delete project
                </Button>
              }
              label="Delete project"
            >
              <Text size="sm">Removes the project, its agents, their runs and their event history.</Text>
            </SettingsRow>
          </SettingsSection>
        )}
      </Stack>
    </Page>
  );
}
