import { Alert, Box, Button, Divider, Group, Text } from "@mantine/core";
import { CircleAlert, ExternalLink } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";

type Props = DependenciesOf<ApplicationGraph, "useBillingGate">;

export const BillingBanner = injectComponent(InternalBillingBanner, ApplicationGraph);

/// Top-of-canvas warning while the tenant's billing blocks run starts (see `useBillingGate`): a flat strip
/// across the top of the page with a hairline under it, as the trail bar. The icon is laid out in our own
/// row, not Mantine's `icon` slot, which top-aligns against a title we don't have.
function InternalBillingBanner(p: Props) {
  const banner = p.useBillingGate();
  if (!banner) {
    return null;
  }

  return (
    <Box flex="0 0 auto">
      <Alert color="red" px="md" py="xs" radius={0} variant="light">
        <Group align="center" gap="sm" wrap="nowrap">
          <Box c="red" flex="0 0 auto" lh={0}>
            <CircleAlert size={20} />
          </Box>
          <Text c="var(--mantine-color-text)" flex={1} size="sm">
            <strong>{banner.title}</strong> {banner.body}
          </Text>
          {banner.cta && banner.portalUrl && (
            <Button
              component="a"
              href={banner.portalUrl}
              rel="noopener noreferrer"
              rightSection={<ExternalLink size={14} />}
              size="xs"
              target="_blank"
            >
              {banner.cta}
            </Button>
          )}
        </Group>
      </Alert>
      <Divider color="var(--pu-hairline)" />
    </Box>
  );
}
