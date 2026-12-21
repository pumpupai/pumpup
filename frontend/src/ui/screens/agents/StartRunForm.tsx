import { Button, FileInput, JsonInput, Stack, Textarea, TextInput } from "@mantine/core";
import { modals } from "@mantine/modals";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ACCEPT } from "@/hooks/uploads";
import type { AgentDetail } from "@/rpc/types";

type Props = DependenciesOf<ApplicationGraph, "useStartRunViewModel"> & { agent: AgentDetail };

const StartRunForm = injectComponent(InternalStartRunForm, ApplicationGraph);

/// Modal content for creating a run manually — an optional name and the run's input: the request text,
/// the data as JSON, and files. On success: refresh the board, toast, close, and open the new session.
function InternalStartRunForm(p: Props) {
  const vm = p.useStartRunViewModel(p.agent);
  const { form } = vm;
  return (
    <form noValidate onSubmit={vm.onSubmit}>
      <Stack>
        <TextInput
          data-autofocus
          key={form.key("name")}
          label="Run name"
          placeholder="e.g. Refund for order #4821"
          {...form.getInputProps("name")}
        />
        <Textarea
          autosize
          description="Optional — what this run should do (in addition to the agent's instructions)."
          key={form.key("text")}
          label="Input text"
          minRows={2}
          placeholder="e.g. Refund in full, the order arrived damaged"
          {...form.getInputProps("text")}
        />
        <JsonInput
          autosize
          description="Case fields for this run. The agent reads them as data."
          key={form.key("data")}
          label="Input data"
          minRows={3}
          {...form.getInputProps("data")}
        />
        <FileInput
          accept={ACCEPT}
          clearable
          description="Optional — files the agent reads as data."
          key={form.key("files")}
          label="Input files"
          multiple
          placeholder="Choose files"
          {...form.getInputProps("files")}
        />
        <Button loading={vm.creating} type="submit">
          Create run
        </Button>
      </Stack>
    </form>
  );
}

/// Open the create-manual-run modal for an agent.
export function openStartRun(agent: AgentDetail) {
  modals.open({ title: `Create manual run · ${agent.name}`, children: <StartRunForm agent={agent} /> });
}
