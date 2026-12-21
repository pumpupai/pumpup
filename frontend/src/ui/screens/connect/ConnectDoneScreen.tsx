import { Center, Stack, Text, Title } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";

type Props = DependenciesOf<ApplicationGraph, "useConnectDoneViewModel">;

export const ConnectDoneScreen = injectComponent(InternalConnectDoneScreen, ApplicationGraph);

/// Where an MCP consent lands, inside its popup. A success closes itself.
function InternalConnectDoneScreen(p: Props) {
  const vm = p.useConnectDoneViewModel();
  return (
    <Center h="100vh" p="md">
      <Stack align="center" gap="xs">
        <Title order={1} size="h4">
          {vm.title}
        </Title>
        <Text c="dimmed" size="sm">
          {vm.message}
        </Text>
      </Stack>
    </Center>
  );
}
