import { Button, Group, TextInput } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { AgentDetail } from "@/rpc/types";

type Props = DependenciesOf<ApplicationGraph, "useAgentNameViewModel"> & { agent: AgentDetail };

export const AgentNameForm = injectComponent(InternalAgentNameForm, ApplicationGraph);

/// The Settings page's name field — only the display name changes here; the rest is edited by the agent.
/// Save is live once the field is dirty; on success: refresh this agent + the list (sidebar
/// names), toast, and rebase dirtiness on the saved name. A rename that lands from elsewhere (MCP,
/// another tab) rebases the untouched field the same way.
function InternalAgentNameForm(p: Props) {
  const vm = p.useAgentNameViewModel(p.agent);
  const { form } = vm;
  return (
    <form noValidate onSubmit={vm.onSubmit}>
      <Group gap="xs" wrap="nowrap">
        <TextInput
          aria-label="Agent name"
          flex={1}
          key={form.key("name")}
          readOnly={!vm.isOwner}
          {...form.getInputProps("name")}
        />
        {vm.isOwner && (
          <Button disabled={!vm.dirty} loading={vm.saving} size="sm" type="submit" variant="default">
            Save
          </Button>
        )}
      </Group>
    </form>
  );
}
