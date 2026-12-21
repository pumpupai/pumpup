import { Anchor, Badge, Stack, Text } from "@mantine/core";
import { ClipboardList } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { EditWithAssistantButton } from "@/ui/common/components/EditWithAssistantButton";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { TriggerCard } from "@/ui/common/components/TriggerCard";
import type { FormTrigger } from "./FormsViewModel";

type Props = DependenciesOf<ApplicationGraph, "useFormsViewModel"> & { projectId: string };

export const FormsScreen = injectComponent(InternalFormsScreen, ApplicationGraph);

/// The project's forms, a card per form; each opens its fill page, where it is filled in and shared.
function InternalFormsScreen(p: Props) {
  const vm = p.useFormsViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page
      actions={vm.canChat && <EditWithAssistantButton onClick={vm.editForms} />}
      size={PAGE_WIDTH}
      subtitle={
        <Text c="dimmed" lh="md">
          Run an agent when someone fills in a form, here or through its public link.
        </Text>
      }
      title="Forms"
    >
      {vm.noForms ? (
        <Text c="dimmed" size="sm">
          No forms yet.
        </Text>
      ) : (
        <Stack gap="sm">
          {vm.forms.map((form) => (
            <FormCard form={form} key={form.id} />
          ))}
        </Stack>
      )}
    </Page>
  );
}

/// One form: its name (opening the fill page, where it is shared) and the agent it starts, "Public" while it has a
/// public link, and its description.
function FormCard(p: { form: FormTrigger }) {
  const { form } = p;
  return (
    <TriggerCard
      icon={ClipboardList}
      note={form.note}
      right={
        form.isPublic && (
          <Badge color="gray" radius="sm" tt="none" variant="outline">
            Public
          </Badge>
        )
      }
      title={
        <Anchor c="inherit" component={Link} href={form.href} inherit underline="hover">
          {form.name}
        </Anchor>
      }
    >
      {form.description && (
        <Text c="dimmed" lineClamp={2} size="sm">
          {form.description}
        </Text>
      )}
    </TriggerCard>
  );
}
