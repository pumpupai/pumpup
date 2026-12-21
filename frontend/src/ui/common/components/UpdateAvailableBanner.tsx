import { Box, Button, Divider, Group, Text } from "@mantine/core";
import { RefreshCw } from "lucide-react";
import { useObserver } from "react-obsidian";

import { versionMismatched } from "@/infra";

/// A strip across the top of the page, as the install and push banners, once the BE reports a newer FE build than
/// this tab loaded. One-way: refresh is the only action; ignored until the next page load.
export function UpdateAvailableBanner() {
  const [mismatched] = useObserver(versionMismatched);
  if (!mismatched) {
    return null;
  }

  return (
    // Tinted, unlike the install and push banners: this one needs doing, as the old page may break against the new
    // server.
    <Box bg="light-dark(var(--mantine-color-yellow-1), var(--mantine-color-dark-5))" flex="0 0 auto">
      <Group gap="sm" px="md" py="xs" wrap="nowrap">
        <Text flex={1} fw={600} size="sm">
          A new version of Pump Up is ready. Refresh to update.
        </Text>
        <Button leftSection={<RefreshCw size={14} />} onClick={() => window.location.reload()} size="xs">
          Refresh now
        </Button>
      </Group>
      <Divider color="var(--pu-hairline)" />
    </Box>
  );
}
