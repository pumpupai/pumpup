import { ScrollArea, Stack, Text, Title } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { CHAT_WIDTH, ChatDock, ChatInput } from "@/ui/common/components/Chat";
import { Page } from "@/ui/common/components/Page";
import { SkillCards } from "./SkillCards";

type Props = DependenciesOf<ApplicationGraph, "useNewProjectViewModel">;

export const NewProjectScreen = injectComponent(InternalNewProjectScreen, ApplicationGraph);

/// Build a new project — a blank project chat: the question and the skill cards where the lines would be, and the
/// message box below. The project is made only when the first message is sent.
function InternalNewProjectScreen(p: Props) {
  const vm = p.useNewProjectViewModel();
  return (
    <Page fill fluid flush>
      <ScrollArea flex={1} mih={0}>
        <Stack gap="xl" maw={CHAT_WIDTH} mx="auto" px="md" py="xl" w="100%">
          <Stack align="center" gap="xs">
            <Title fz={{ base: "h3", sm: "h2" }} order={1} ta="center">
              {vm.title}
            </Title>
            <Text c="dimmed" ta="center">
              Describe a job or idea and Pump Up will build agentic workflows to run it. Stuck? Ask it anything.
            </Text>
          </Stack>
          <SkillCards cards={vm.cards} disabled={vm.creating} />
        </Stack>
      </ScrollArea>
      <ChatDock onHide={vm.hideStarters} suggestions={vm.starters} suggestionsOpen={vm.startersOpen}>
        <ChatInput
          busy={vm.creating}
          form={vm.form}
          onFocusChange={vm.onFocusChange}
          onSubmit={vm.onSubmit}
          placeholder="Describe a job to automate, or ask the Assistant anything"
        />
      </ChatDock>
    </Page>
  );
}
