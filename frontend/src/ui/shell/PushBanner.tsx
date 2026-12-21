import { Box, Button, Divider, Group, Text } from "@mantine/core";
import { BellRing } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";

export const PushBanner = injectComponent(InternalPushBanner, ApplicationGraph);

/// A strip across the top of the installed app's page asking to turn on notifications — with a hairline under it, as
/// the install banner. It has no close: it goes once push is on.
function InternalPushBanner(p: DependenciesOf<ApplicationGraph, "usePushBannerViewModel">) {
  const vm = p.usePushBannerViewModel();
  if (!vm.shown) {
    return null;
  }
  return (
    <Box flex="0 0 auto">
      <Group gap="sm" px="md" py="xs" wrap="nowrap">
        <Text flex={1} size="sm">
          Get notified when agents need you
        </Text>
        <Button color="green" leftSection={<BellRing size={14} />} loading={vm.busy} onClick={vm.enable} size="xs">
          Enable
        </Button>
      </Group>
      <Divider color="var(--pu-hairline)" />
    </Box>
  );
}
