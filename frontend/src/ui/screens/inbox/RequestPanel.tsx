import { Alert, Button, Text } from "@mantine/core";
import { ArrowUpRight } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { DiscussButton } from "@/ui/common/components/DiscussButton";
import { Dot } from "@/ui/screens/agents/Dot";
import { RequestSection } from "@/ui/screens/agents/SessionView";
import type { SessionVM } from "@/ui/screens/agents/SessionViewModel";
import { DetailPanel } from "./MasterDetail";

type Props = DependenciesOf<ApplicationGraph, "useRequestPanelViewModel"> & {
  runId: string;
};

export const RequestPanel = injectComponent(InternalRequestPanel, ApplicationGraph);

/// The Inbox's request detail — the request leads: its summary, attachments, the agent's suggestion and
/// the answer, with the run named quietly above and "Open run" for its progress, data and history. It is
/// the run page's own request section (the same form, validation, answers and drafts), without the rest
/// of the run inspector.
function InternalRequestPanel(p: Props) {
  const vm = p.useRequestPanelViewModel(p.runId);
  return (
    <DetailPanel
      actions={
        <>
          {vm.discuss && <DiscussButton onClick={vm.discuss} />}
          {vm.runPath && (
            <Button
              color="gray"
              component={Link}
              href={vm.runPath}
              rightSection={<ArrowUpRight size={14} />}
              size="xs"
              variant="subtle"
            >
              Open run
            </Button>
          )}
        </>
      }
      meta={
        vm.request && (
          <>
            <Dot color={vm.request.dotColor} />
            <Text flex="0 0 auto" size="sm">
              {vm.request.kindLabel}
            </Text>
            {/* Its own item, so the meta line's gap spaces it evenly on both sides. */}
            <Text flex="0 0 auto" size="sm">
              ·
            </Text>
            <Text size="sm" truncate>
              {vm.request.time}
            </Text>
          </>
        )
      }
      title={vm.title}
    >
      <PanelBody vm={vm.session} />
    </DetailPanel>
  );
}

/// The open request — without its own box, as the panel is one — or why there isn't one to answer.
function PanelBody(p: { vm: SessionVM }) {
  const { vm } = p;
  if (vm.loading) {
    return (
      <Text c="dimmed" size="sm">
        Loading…
      </Text>
    );
  }
  if (vm.loadError) {
    return (
      <Alert color="red" variant="light">
        Couldn't load this run: {vm.loadError.message}
      </Alert>
    );
  }
  if (vm.requestError) {
    return (
      <Alert color="red" variant="light">
        Couldn't load the request: {vm.requestError.message}
      </Alert>
    );
  }
  if (!vm.openRequest) {
    return (
      <Text c="dimmed" size="sm">
        Nothing is waiting on you in this run.
      </Text>
    );
  }
  return (
    <RequestSection
      answerTag={vm.answerTag}
      attachmentsFor={vm.attachmentsFor}
      key={vm.openRequest.requestId}
      live={vm.openRequestLive}
      request={vm.openRequest}
    />
  );
}
