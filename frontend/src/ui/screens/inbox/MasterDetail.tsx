import { ActionIcon, Box, Divider, Flex, Group, ScrollArea, Stack, Text, Title } from "@mantine/core";
import { ChevronLeft } from "lucide-react";
import type { ReactNode } from "react";
import { HAIRLINE } from "@/ui/common/surfaces";

/// The list column's width on both Inbox tabs.
const LIST_W = "clamp(320px, 30vw, 440px)";

type Props = {
  /// The top of the list column, over a divider.
  header: ReactNode;
  /// Shown in place of the rows while they load or when there are none; null shows the rows.
  listNote: string | null;
  /// The list's rows.
  children: ReactNode;
  /// The right-hand pane: the open item, or the caller's empty state.
  detail: ReactNode;
  /// Under `sm` the list and the detail share one pane: the detail replaces the list while an item is open.
  detailOpen: boolean;
};

/// An Inbox tab's master-detail body: the list (left) beside the open item (right).
export function MasterDetail(p: Props) {
  return (
    <Flex flex={1} mih={0}>
      <Flex
        direction="column"
        display={{ base: p.detailOpen ? "none" : "flex", sm: "flex" }}
        flex="0 0 auto"
        w={{ base: "100%", sm: LIST_W }}
      >
        {p.header}
        <Divider />
        <ScrollArea flex={1} mih={0}>
          {p.listNote ? (
            <Text c="dimmed" display="block" p="md" size="sm">
              {p.listNote}
            </Text>
          ) : (
            p.children
          )}
        </ScrollArea>
      </Flex>

      <Divider orientation="vertical" visibleFrom="sm" />

      <Box display={{ base: p.detailOpen ? "block" : "none", sm: "block" }} flex={1} mih={0} miw={0}>
        {p.detail}
      </Box>
    </Flex>
  );
}

type DetailProps = {
  title: ReactNode;
  /// The dimmed line under the title, at its left.
  meta: ReactNode;
  /// Buttons at the right of the meta line.
  actions: ReactNode;
  /// Phones only: a back button before the title, returning to the list.
  onBack?: () => void;
  /// The scrolling body under the hairline.
  children: ReactNode;
};

/// The open item on an Inbox tab: the title, then the dimmed meta line with the actions at its right, over a
/// hairline; the body scrolls below.
export function DetailPanel(p: DetailProps) {
  return (
    <Stack gap={0} h="100%">
      <Group align="flex-start" gap="sm" p="md" wrap="nowrap">
        {p.onBack && (
          <ActionIcon aria-label="Back" color="gray" flex="0 0 auto" onClick={p.onBack} variant="subtle">
            <ChevronLeft size={18} />
          </ActionIcon>
        )}
        <Stack flex={1} gap="xs" miw={0}>
          <Title fw={500} lineClamp={2} order={2} size="h6">
            {p.title}
          </Title>
          {/* The actions drop under the meta line when a narrow screen has no room for both. */}
          <Group gap="xs" justify="space-between">
            <Group c="dimmed" gap="xs" miw={0} wrap="nowrap">
              {p.meta}
            </Group>
            <Group flex="0 0 auto" gap="xs" wrap="nowrap">
              {p.actions}
            </Group>
          </Group>
        </Stack>
      </Group>
      <Divider color={HAIRLINE} />
      <ScrollArea flex={1} mih={0}>
        <Box p="md">{p.children}</Box>
      </ScrollArea>
    </Stack>
  );
}
