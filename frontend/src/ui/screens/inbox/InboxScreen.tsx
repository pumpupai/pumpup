import {
  ActionIcon,
  Alert,
  Badge,
  Button,
  Card,
  Center,
  Divider,
  EmptyState,
  Flex,
  Group,
  type MantineColor,
  SegmentedControl,
  Tooltip,
} from "@mantine/core";
import { Bell, BellOff, BellRing, ChevronLeft, ChevronRight, Inbox, ListTodo, type LucideIcon } from "lucide-react";
import { type ReactNode, useEffect, useRef } from "react";
import type { DependenciesOf } from "react-obsidian";
import { injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { Page } from "@/ui/common/components/Page";
import { SessionRow } from "@/ui/screens/agents/SessionRow";
import { statusColor } from "@/ui/screens/agents/sessionDisplay";
import { NotFoundScreen } from "@/ui/screens/error/not-found/NotFoundScreen";
import classes from "./InboxScreen.module.css";
import type { InboxTab, InboxVM } from "./InboxViewModel";
import { MasterDetail } from "./MasterDetail";
import { NotificationsTab } from "./NotificationsTab";
import { RequestPanel } from "./RequestPanel";

/// `tab` is the path's tab segment, absent for Requests.
type Props = DependenciesOf<ApplicationGraph, "useInboxViewModel"> & { projectId: string; tab?: string };

export const InboxScreen = injectComponent(InternalInboxScreen, ApplicationGraph);

/// A project's Inbox, one rounded card filling the space, in two tabs: Requests — the action queue of its runs waiting on
/// a person (left) beside the selected request (right) — and Notifications, its agents' notes. The sidebar names the
/// page, so it has no title row; the tabs head the list column.
function InternalInboxScreen(p: Props) {
  const vm = p.useInboxViewModel(p.projectId, p.tab);
  if (vm.tab === null) {
    return <NotFoundScreen />;
  }
  return (
    <Page fill fluid flush navNamed title="Inbox">
      {/* One rounded card, flush with the rail and the pane at its sides, a small step in from top and bottom. */}
      <Card flex={1} mih={0} my="xs" padding={0} radius="md" variant="surface">
        {vm.tab === "requests" ? (
          <InboxBody header={<ListHeader tab={vm.tab} vm={vm} />} vm={vm} />
        ) : (
          <NotificationsTab header={<ListHeader tab={vm.tab} vm={vm} />} projectId={p.projectId} />
        )}
      </Card>
    </Page>
  );
}

/// The top of the list column on both tabs: the Requests / Notifications switch, and the push bell at the right. Inset
/// as the list's rows are, so the switch lines up with their dots and the bell with their times. On a phone's Requests
/// tab previous/next take the bell's place, to save a row.
function ListHeader(p: { vm: InboxVM; tab: InboxTab }) {
  const { vm } = p;
  return (
    <Group flex="0 0 auto" gap="sm" justify="space-between" px="md" py="xs" wrap="nowrap">
      <SegmentedControl
        classNames={{ control: classes.tab }}
        data={[
          {
            value: "requests",
            // Orange, as the dot of a request that waits on someone.
            label: <TabLabel color={statusColor("WAITING")} count={vm.waitingLabel} icon={ListTodo} text="Requests" />,
          },
          {
            value: "notifications",
            // Blue, as the unread dot on a note.
            label: <TabLabel color="blue" count={vm.unreadLabel} icon={Bell} text="Notifications" />,
          },
        ]}
        onChange={vm.changeTab}
        value={p.tab}
        w="fit-content"
      />
      {vm.focus && p.tab === "requests"
        ? vm.viewingId && <FocusPager vm={vm} />
        : vm.pushShown && (
            <Tooltip label={vm.pushTooltip} withArrow>
              <ActionIcon
                aria-label={vm.pushTooltip}
                // Grey like the page's other icon buttons; only the glyph turns green while push is on.
                c={vm.pushOn ? "green.7" : "dimmed"}
                color="gray"
                loading={vm.pushBusy}
                onClick={vm.togglePush}
                size="lg"
                variant="subtle"
              >
                {vm.pushOn ? <BellRing size={18} strokeWidth={1.5} /> : <BellOff size={18} strokeWidth={1.5} />}
              </ActionIcon>
            </Tooltip>
          )}
    </Group>
  );
}

/// Previous and next through the queue in Focus.
function FocusPager(p: { vm: InboxVM }) {
  const { vm } = p;
  return (
    <ActionIcon.Group flex="0 0 auto">
      <ActionIcon aria-label="Previous" disabled={!vm.canPrev} onClick={vm.selectPrev} size="lg" variant="default">
        <ChevronLeft size={18} />
      </ActionIcon>
      <ActionIcon aria-label="Next" disabled={!vm.canNext} onClick={vm.selectNext} size="lg" variant="default">
        <ChevronRight size={18} />
      </ActionIcon>
    </ActionIcon.Group>
  );
}

/// A tab's icon and name and, when there is one, its count, spaced as Mantine's own icon-label example. The badge never
/// shrinks, so a narrow segment cannot squeeze it to nothing; its colour is one shade darker than the default fill.
function TabLabel(p: { icon: LucideIcon; text: string; count: string | null; color: MantineColor }) {
  const { icon: Icon } = p;
  return (
    <Group gap="xs" wrap="nowrap">
      <Icon size={16} />
      {p.text}
      {p.count && (
        <Badge color={`${p.color}.7`} flex="0 0 auto" size="sm">
          {p.count}
        </Badge>
      )}
    </Group>
  );
}

/// The queue: Focus on a phone, the Reader on a computer.
function InboxBody(p: { vm: InboxVM; header: ReactNode }) {
  const { vm } = p;
  if (vm.loadFailed) {
    return (
      <Center flex={1}>
        <Alert color="red" variant="light">
          <Group gap="md">
            Couldn't load the Inbox.
            <Button color="red" onClick={vm.reload} size="xs" variant="light">
              Retry
            </Button>
          </Group>
        </Alert>
      </Center>
    );
  }
  return vm.focus ? <InboxFocus header={p.header} vm={vm} /> : <InboxPane header={p.header} vm={vm} />;
}

/// Focus, on a phone — one request at a time, with previous/next in the header;
/// answering opens the next.
function InboxFocus(p: { vm: InboxVM; header: ReactNode }) {
  const { vm } = p;
  return (
    <Flex direction="column" flex={1} mih={0}>
      {p.header}
      <Divider />
      {!vm.loading && !vm.viewingId ? (
        <Center flex={1}>
          <InboxEmpty />
        </Center>
      ) : (
        <FocusBody vm={vm} />
      )}
    </Flex>
  );
}

/// The request in Focus; previous/next sit in the header (`FocusPager`).
function FocusBody(p: { vm: InboxVM }) {
  const { vm } = p;
  return (
    <Flex direction="column" flex={1} gap="md" mih={0} p="md">
      <Card flex={1} mih={0} padding={0} radius="md" variant="surface">
        {vm.viewingId && <RequestPanel key={vm.viewingId} runId={vm.viewingId} />}
      </Card>
    </Flex>
  );
}

/// The Reader, the master-detail body — the queue (left) beside the selected request (right).
function InboxPane(p: { vm: InboxVM; header: ReactNode }) {
  const { vm } = p;
  const viewingRow = useRef<HTMLDivElement>(null);

  // Keep the selection visible in the scrolling list, as answering moves it to the next request. Braced body: scrollIntoView
  // returns a Promise in current Chrome, which a concise arrow would hand React as a "destroy fn".
  // biome-ignore lint/correctness/useExhaustiveDependencies: re-run only when the viewed row changes
  useEffect(() => {
    viewingRow.current?.scrollIntoView({ block: "nearest" });
  }, [vm.viewingId]);

  return (
    <MasterDetail
      detail={
        vm.viewingId ? (
          <RequestPanel key={vm.viewingId} runId={vm.viewingId} />
        ) : (
          <Center h="100%">
            <InboxEmpty />
          </Center>
        )
      }
      detailOpen={vm.viewingId !== null}
      header={p.header}
      listNote={vm.listNote}
    >
      {vm.rows.map((row) => (
        <div key={row.session.id} ref={row.viewing ? viewingRow : undefined}>
          <SessionRow {...row} />
        </div>
      ))}
    </MasterDetail>
  );
}

/// The Requests tab with nothing waiting: what the Inbox is for, so a new user knows why to come back to it.
function InboxEmpty() {
  return (
    <EmptyState
      description="Your agents open tickets here when they need your approval or input."
      icon={<Inbox />}
      maw={420}
      size="sm"
      title="Nothing needs you right now"
    />
  );
}
