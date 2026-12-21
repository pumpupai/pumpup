import { Button, Stack, Textarea } from "@mantine/core";
import { modals } from "@mantine/modals";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { RunDetail } from "@/rpc/types";
import { KINDS, type RunReasonKind } from "./RunReasonViewModel";

type Props = DependenciesOf<ApplicationGraph, "useRunReasonViewModel"> & { kind: RunReasonKind; detail: RunDetail };

const RunReasonForm = injectComponent(InternalRunReasonForm, ApplicationGraph);

/// Modal content for stopping or resuming a run — an optional reason, recorded on the run (stop) or as a
/// human note the agent reads next turn (resume). On success: refresh the run, the lists, and the thread, toast, close.
function InternalRunReasonForm(p: Props) {
  const vm = p.useRunReasonViewModel(p.kind, p.detail);
  const { form } = vm;
  return (
    <form noValidate onSubmit={vm.onSubmit}>
      <Stack>
        <Textarea
          autosize
          data-autofocus
          key={form.key("reason")}
          label="Reason"
          minRows={2}
          placeholder={vm.placeholder}
          {...form.getInputProps("reason")}
        />
        <Button color={vm.color} loading={vm.pending} type="submit">
          {vm.title}
        </Button>
      </Stack>
    </form>
  );
}

/// Open the stop-run modal for a run.
export function openStopRun(detail: RunDetail) {
  modals.open({ title: KINDS.stop.title, children: <RunReasonForm detail={detail} kind="stop" /> });
}

/// Open the resume-run modal for a run.
export function openResumeRun(detail: RunDetail) {
  modals.open({ title: KINDS.resume.title, children: <RunReasonForm detail={detail} kind="resume" /> });
}
