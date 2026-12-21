import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ChatDock, ChatInput, ChatLines } from "@/ui/common/components/Chat";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { Page } from "@/ui/common/components/Page";

type Props = DependenciesOf<ApplicationGraph, "useProjectChatViewModel"> & { projectId: string };

export const ProjectChatScreen = injectComponent(InternalProjectChatScreen, ApplicationGraph);

/// The project's chat — full width, so the scrollbar sits at the window's edge.
function InternalProjectChatScreen(p: Props) {
  const vm = p.useProjectChatViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  return (
    <Page fill fluid flush>
      <ChatLines busy={vm.busy} rows={vm.rows} />
      <ChatDock onHide={vm.hideSuggestions} suggestions={vm.suggestions} suggestionsOpen={vm.suggestionsOpen}>
        <ChatInput
          attach={vm.attach}
          busy={vm.busy}
          form={vm.form}
          onFocusChange={vm.onFocusChange}
          onStop={vm.onStop}
          onSubmit={vm.onSubmit}
        />
      </ChatDock>
    </Page>
  );
}
