import { Box, Button, Center, Divider, EmptyState, Group, Stack, Text, UnstyledButton } from "@mantine/core";
import clsx from "clsx";
import { ArrowUpRight, Bell } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { DiscussButton } from "@/ui/common/components/DiscussButton";
import { MarkdownDocument } from "@/ui/common/components/MarkdownDocument";
import { Dot } from "@/ui/screens/agents/Dot";
import rowClasses from "@/ui/screens/agents/SessionRow.module.css";
import { DetailPanel, MasterDetail } from "./MasterDetail";
import type { NoteRow } from "./NotificationsViewModel";

/// `header` is the Inbox's own (its tabs and the push bell), at the top of the list column.
type Props = DependenciesOf<ApplicationGraph, "useNotificationsViewModel"> & { projectId: string; header: ReactNode };

export const NotificationsTab = injectComponent(InternalNotificationsTab, ApplicationGraph);

/// The project's agent notes (left, newest first) beside the open one (right); on a phone, the list until a row is tapped.
function InternalNotificationsTab(p: Props) {
  const vm = p.useNotificationsViewModel(p.projectId);
  return (
    <MasterDetail
      detail={
        vm.viewing ? (
          <NoteDetail canChat={vm.canChat} onClose={vm.onCloseDetail} row={vm.viewing} />
        ) : (
          <Center h="100%">
            <EmptyState description="No notification open." icon={<Bell />} size="sm" />
          </Center>
        )
      }
      detailOpen={vm.viewing !== null}
      header={
        <>
          {p.header}
          <Divider />
          {/* The count, dimmed, with Dismiss all at the right. */}
          <Group flex="0 0 auto" justify="space-between" px="md" py="xs">
            <Text c="dimmed" size="xs">
              {vm.countLabel}
            </Text>
            <Button
              color="gray"
              disabled={vm.rows.length === 0}
              onClick={vm.dismissAll}
              size="compact-xs"
              variant="subtle"
            >
              Dismiss all
            </Button>
          </Group>
        </>
      }
      listNote={vm.listNote}
    >
      {vm.rows.map((row) => (
        <NoteListRow key={row.id} row={row} />
      ))}
    </MasterDetail>
  );
}

/// One note in the list: its title, the relative time, and a dot while unread.
function NoteListRow(p: { row: NoteRow }) {
  const { row } = p;
  return (
    <Box className={clsx(rowClasses.row, row.selected && rowClasses.rowViewing)}>
      <Group
        align="flex-start"
        component={UnstyledButton}
        gap="sm"
        onClick={row.onOpen}
        px="md"
        py="sm"
        ta="left"
        w="100%"
        wrap="nowrap"
      >
        <Text flex={1} fw={row.unread ? 500 : 400} lineClamp={2} miw={0} size="xs">
          {row.title}
        </Text>
        <Stack align="flex-end" gap="xs">
          <Text c="dimmed" size="xs">
            {row.time}
          </Text>
          {row.unread && <Dot color="blue" />}
        </Stack>
      </Group>
    </Box>
  );
}

/// The open note, headed as the Inbox's request panel is: the title, then the time with Discuss with Assistant (the
/// owner's), Open run and Dismiss at the right; its markdown body scrolls below.
function NoteDetail(p: { row: NoteRow; canChat: boolean; onClose: (() => void) | undefined }) {
  const { row } = p;
  return (
    <DetailPanel
      actions={
        <>
          {p.canChat && <DiscussButton onClick={row.onDiscuss} />}
          <Button
            color="gray"
            component={Link}
            href={row.path}
            rightSection={<ArrowUpRight size={14} />}
            size="xs"
            variant="subtle"
          >
            Open run
          </Button>
          <Button color="gray" onClick={row.onDismiss} size="xs" variant="subtle">
            Dismiss
          </Button>
        </>
      }
      meta={
        <Text size="sm" truncate>
          {row.time}
        </Text>
      }
      onBack={p.onClose}
      title={row.title}
    >
      <MarkdownDocument>{row.body}</MarkdownDocument>
    </DetailPanel>
  );
}
