import { Button, Group, Paper, Popover, Stack, Switch, Text, Textarea } from "@mantine/core";
import { Send, Share2 } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { CopyField } from "@/ui/common/components/CopyField";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { Page } from "@/ui/common/components/Page";
import { FieldInput } from "@/ui/screens/agents/FieldInput";
import type { FormFillVM, ShareState } from "./FormFillViewModel";

/// The page's column; `public-web/public.css` mirrors it for the public form page.
const FORM_WIDTH = 720;

type Props = DependenciesOf<ApplicationGraph, "useFormFillViewModel"> & { projectId: string; formId: string };

export const FormFillScreen = injectComponent(InternalFormFillScreen, ApplicationGraph);

/// One project form to fill in, with "Share" for its public link at the top right: its description, then in one bordered
/// panel a control per field, the notes box, Submit (which starts a run) and the "Submit another" switch.
function InternalFormFillScreen(p: Props) {
  const vm = p.useFormFillViewModel(p.projectId, p.formId);
  const { formRow } = vm;
  if (!formRow) {
    return <NotLoaded loading={vm.loading} noun="Form" />;
  }
  return (
    <Page actions={<SharePopover vm={vm} />} crumbs={vm.crumbs} size={FORM_WIDTH} title={formRow.name}>
      <Stack gap="lg">
        <Text c="dimmed" size="sm">
          {formRow.description}
        </Text>
        <Paper p={{ base: "md", sm: "xl" }} radius="md" variant="surface">
          <form noValidate onSubmit={vm.submit}>
            <Stack gap="lg">
              {vm.fields.map((f) => (
                <FieldInput field={f} key={f.id} vm={vm} />
              ))}
              <Textarea autosize label="Anything else?" minRows={2} {...vm.notes.getInputProps()} />
              <Group gap="lg">
                <Button disabled={vm.uploading} leftSection={<Send size={14} />} loading={vm.submitting} type="submit">
                  Submit
                </Button>
                <Switch
                  checked={vm.another}
                  label="Submit another"
                  onChange={(e) => vm.setAnother(e.currentTarget.checked)}
                />
              </Group>
            </Stack>
          </form>
        </Paper>
      </Stack>
    </Page>
  );
}

/// "Share": the public link — the owner's switch and, while on, the link to copy or open. A member sees the link or
/// that there is none.
function SharePopover(p: { vm: FormFillVM }) {
  const { vm } = p;
  return (
    <Popover position="bottom-end" shadow="md" width={360} withArrow>
      <Popover.Target>
        <Button color="gray" leftSection={<Share2 size={14} strokeWidth={1.5} />} size="xs" variant="default">
          Share
        </Button>
      </Popover.Target>
      <Popover.Dropdown>
        <ShareBody share={vm.share} vm={vm} />
      </Popover.Dropdown>
    </Popover>
  );
}

/// The popover's body for the viewer: the owner's switch, the link to copy or open, or that there is none.
function ShareBody(p: { share: ShareState; vm: FormFillVM }) {
  const { share, vm } = p;
  switch (share.type) {
    case "Owner":
      return (
        <Stack gap="sm">
          <Switch
            checked={share.publicUrl !== null}
            description="Anyone with the link can fill it in, without signing in."
            disabled={vm.savingPublic}
            label="Public link"
            onChange={(e) => vm.togglePublic(e.currentTarget.checked)}
            size="sm"
          />
          {share.publicUrl && <CopyField label="public link" open value={share.publicUrl} />}
        </Stack>
      );
    case "Member":
      return <CopyField label="public link" open value={share.publicUrl} />;
    case "NoLink":
      return (
        <Text c="dimmed" size="sm">
          This form has no public link.
        </Text>
      );
  }
}
