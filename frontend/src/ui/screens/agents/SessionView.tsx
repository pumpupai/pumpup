import {
  Accordion,
  Alert,
  Anchor,
  Badge,
  Box,
  Button,
  Divider,
  Fieldset,
  Flex,
  Group,
  Loader,
  Menu,
  Paper,
  ScrollArea,
  SimpleGrid,
  Stack,
  Table,
  Text,
  Textarea,
  Timeline,
  Typography,
  UnstyledButton,
} from "@mantine/core";
import {
  ArrowRight,
  ArrowUpRight,
  Check,
  CheckCheck,
  ChevronDown,
  ChevronRight,
  CircleUser,
  FileText,
  MessageCircleQuestion,
  Pencil,
  X,
} from "lucide-react";
import { Fragment, type ReactNode, useEffect, useRef, useState } from "react";
import Markdown from "react-markdown";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import * as R from "remeda";
import { Link } from "wouter";
import { assertNever } from "@/common/utils";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import type { ObjectId } from "@/rpc/runtime";
import type {
  ElicitationProvided,
  EventRow,
  JoinStrategy,
  Payload,
  RequestDetail,
  ResultsPublished,
  RunDetail,
  RunsJoined,
  RunsStarted,
  Status,
} from "@/rpc/types";
import { DiscussButton } from "@/ui/common/components/DiscussButton";
import markdownClasses from "@/ui/common/components/Markdown.module.css";
import { MarkdownDocument } from "@/ui/common/components/MarkdownDocument";
import { type Crumb, FillPageHeader } from "@/ui/common/components/PageHeader";
import { ReportModal } from "@/ui/common/components/report/ReportModal";
import { TableFrame } from "@/ui/common/components/TableFrame";
import { HAIRLINE, SHEET_BG, SHEET_BORDER } from "@/ui/common/surfaces";
import { relative } from "@/ui/common/time";
import { MetadataValue } from "@/ui/screens/context/MetadataValue";
import { type MetadataItem, metadataRows } from "@/ui/screens/context/metadataDisplay";
import { ApprovalRecommendation, recommendationSummary } from "./ApprovalRecommendation";
import { Attachments, ImageGallery, isImage, type ResolvedAttachment } from "./Attachments";
import { Dot } from "./Dot";
import { FieldInput } from "./FieldInput";
import type { RequestVM } from "./RequestViewModel";
import { SectionHeader } from "./SectionHeader";
import { SessionActionsMenu } from "./SessionActionsMenu";
import { ChecklistItems } from "./SessionChecklist";
import { PingDot, SessionStatusBadge } from "./SessionStatusBadge";
import classes from "./SessionView.module.css";
import type { RunArea, RunFile, StepVisit } from "./SessionViewModel";
import { StartedRuns } from "./StartedRuns";
import { StepGroupIcon } from "./StepGroupIcon";
import {
  EVENT_ICONS,
  eventActor,
  eventTone,
  ORIGIN_ICONS,
  outcomeTone,
  requestNoun,
  statusColor,
  stopTone,
} from "./sessionDisplay";

/// The shared surface tint — MUTED gray marks the request callout and completed/secondary work
/// surfaces (the open request's yellow left edge + shadow is `classes.handoff`).
const MUTED_BG = "light-dark(var(--mantine-color-gray-0), var(--mantine-color-dark-6))";

type Props = DependenciesOf<ApplicationGraph, "useSessionViewModel"> & {
  sessionId: string;
  /// The page trail, project › run.
  crumbs: Crumb[];
};

export const SessionView = injectComponent(InternalSessionView, ApplicationGraph);

/// The run detail — the page header (trail, name, status, provenance strip) over the work column (a halt
/// notice, a callout pointing to the open request in the Inbox, the runs it started, over the visit cards, each
/// with its checklist and log) beside the context rail (the output, input and working areas — absent when all are
/// empty; on a narrow pane they sit in the work column, above Progress). The body of the run page.
function InternalSessionView(p: Props) {
  const vm = p.useSessionViewModel(p.sessionId);
  if (vm.loading) {
    return (
      <Text c="dimmed" p="md" size="sm">
        Loading…
      </Text>
    );
  }
  if (vm.loadError) {
    return (
      <Text c="red" p="md" size="sm">
        Couldn't load this run: {vm.loadError.message}
      </Text>
    );
  }
  if (!vm.detail) {
    return (
      <Text c="dimmed" p="md" size="sm">
        Run not found.
      </Text>
    );
  }
  const detail = vm.detail;
  return (
    <Flex direction="column" h="100%">
      <SessionHeader
        canChat={vm.canChat}
        crumbs={p.crumbs}
        detail={detail}
        discussInChat={vm.discussInChat}
        parentLink={vm.parentLink}
        startedAtText={vm.startedAtText}
        startedText={vm.startedText}
      />
      <Divider color={HAIRLINE} />
      <Flex flex={1} mih={0}>
        <Box flex={1} mih={0} miw={0}>
          <ScrollArea h="100%" scrollbars="y" type="hover">
            <Stack gap="lg" p="md">
              {vm.halted && <HaltedBanner reason={detail.stopReason} status={detail.status} />}
              {vm.requestError && (
                <Text c="red" size="sm">
                  Couldn't load the open request: {vm.requestError.message}
                </Text>
              )}
              {vm.openRequest && vm.openRequestLive && (
                <PendingRequest
                  href={routes.projectInboxSession(detail.projectId, detail.id)}
                  noun={requestNoun(vm.openRequest.payload)}
                />
              )}
              <StartedRuns run={detail} />
              {vm.showRail && (
                <Box className={classes.areasInline}>
                  <RunAreas areas={vm.areas} />
                </Box>
              )}
              <StepCards
                attachmentsFor={vm.attachmentsFor}
                status={detail.status}
                stepLabel={vm.stepLabel}
                visits={vm.visits}
              />
            </Stack>
          </ScrollArea>
        </Box>
        {vm.showRail && (
          <Box className={classes.sideRail} flex="0 0 auto" mih={0}>
            <ScrollArea h="100%" scrollbars="y" type="hover">
              <Box p="md">
                <RunAreas areas={vm.areas} />
              </Box>
            </ScrollArea>
          </Box>
        )}
      </Flex>
    </Flex>
  );
}

/// The run's areas, one section each behind a divider — in the rail, and inline in the work column
/// on a narrow pane (CSS shows one of the two).
function RunAreas(p: { areas: RunArea[] }) {
  return (
    <Stack gap="lg">
      {p.areas.map((area, i) => (
        <Fragment key={area.title}>
          {i > 0 && <Divider />}
          <AreaSection area={area} />
        </Fragment>
      ))}
    </Stack>
  );
}

/// The page header — the trail, the run name, then one line under it: the run's status and how/when/by whom it
/// started (behind its origin glyph — a link to the run that started it, when there is one), with the ⋮ menu at its
/// end. The line wraps on a phone rather than truncating.
function SessionHeader(p: {
  crumbs: Crumb[];
  detail: RunDetail;
  startedText: string;
  parentLink: { name: string; href: string } | null;
  startedAtText: string;
  canChat: boolean;
  discussInChat: (run: RunDetail) => void;
}) {
  const { detail } = p;
  const OriginIcon = ORIGIN_ICONS[detail.origin.type];
  return (
    <FillPageHeader
      actions={p.canChat && <DiscussButton onClick={() => p.discussInChat(detail)} />}
      crumbs={p.crumbs}
      subtitle={
        <Group align="center" gap="xs" justify="space-between" wrap="nowrap">
          <Group gap="xs" miw={0}>
            <SessionStatusBadge status={detail.status} />
            <Group c="dimmed" gap="xxs" wrap="nowrap">
              <Box lh={0}>
                <OriginIcon size={13} />
              </Box>
              {p.parentLink ? (
                <Text size="xs">
                  Started by{" "}
                  <Anchor c="dimmed" component={Link} href={p.parentLink.href} inherit underline="always">
                    {p.parentLink.name}
                  </Anchor>
                  {p.startedAtText}
                </Text>
              ) : (
                <Text size="xs">Started {p.startedText}</Text>
              )}
            </Group>
          </Group>
          <SessionActionsMenu detail={detail} />
        </Group>
      }
      title={detail.name}
    />
  );
}

/// The halt notice atop the work column — why a cancelled / errored run is parked (Resume lives in
/// the ⋮ menu).
function HaltedBanner(p: { status: Status; reason: string | null }) {
  const tone = stopTone(p.status);
  return (
    <Alert color={tone.color} title={tone.title} variant="light">
      {p.reason ?? "No reason recorded."}
    </Alert>
  );
}

/// The current step's leading indicator — the same motion as the status chip, in the circle: a
/// spinner while the agent runs, the pinging dot while blocked on a human, a plain dot on stops.
function CurrentBullet(p: { status: Status }) {
  if (p.status === "RUNNING") {
    return <Loader color={statusColor(p.status)} size={12} />;
  }
  const fill = `${statusColor(p.status)}.6`;
  return p.status === "WAITING" ? <PingDot color={fill} /> : <Box bdrs="xl" bg={fill} h={8} w={8} />;
}

/// The run's path as a timeline, oldest visit on top — one node per visit, a gray double tick as the
/// bullet once completed (the run's status motion on the current one). Every entry before the last
/// reads completed, and a DONE run's terminal step joins them: "Done" there is the ticket being
/// complete, not a state worth a second badge. The latest visit starts open, the rest folded; opening one lays
/// its log onto the same line, as lighter nodes under the step.
function StepCards(p: { visits: StepVisit[]; status: Status; attachmentsFor: AttachmentsFor; stepLabel: StepLabel }) {
  const last = p.visits.length - 1;
  // null until the reader opens or folds a visit: until then the latest one is open, and follows the run as it moves on.
  const [picked, setPicked] = useState<ReadonlySet<number> | null>(null);
  const open = picked ?? new Set([last]);

  function toggle(i: number) {
    const next = new Set(open);
    if (!next.delete(i)) {
      next.add(i);
    }
    setPicked(next);
  }

  // Timeline reads its items in order, so a step's log nodes go into the one list straight after it.
  const items: ReactNode[] = [];
  for (const [i, v] of p.visits.entries()) {
    const expanded = open.has(i);
    items.push(
      <StepCard
        completed={i < last || p.status === "DONE"}
        expanded={expanded}
        // A revisited step is a second node — (visit index, stepId) is its identity.
        key={`${i}-${v.stepId}`}
        onToggle={() => toggle(i)}
        status={p.status}
        visit={v}
      />,
    );
    if (expanded) {
      for (const e of v.events) {
        items.push(
          <HistoryItem attachmentsFor={p.attachmentsFor} event={e} key={`${i}-${e.id}`} stepLabel={p.stepLabel} />,
        );
      }
    }
  }
  return (
    <Stack gap="sm">
      <SectionHeader>Progress</SectionHeader>
      <Timeline bulletSize={20} classNames={{ itemBullet: classes.bullet }} color="gray" lineWidth={2}>
        {items}
      </Timeline>
    </Stack>
  );
}

/// One visit on the progress timeline — a gray double tick once completed (the run's status motion
/// on the current step), the group glyph beside its label as the title, the relative completion time
/// trailing. Opened, it shows the step's checklist snapshot; its log follows as nodes of its own. A
/// visit with neither is the title alone. `__active`/`__lineActive`/`__align` are injected by
/// `Timeline` and forwarded on.
function StepCard(p: {
  visit: StepVisit;
  completed: boolean;
  status: Status;
  expanded: boolean;
  onToggle: () => void;
  __active?: boolean;
  __lineActive?: boolean;
  __align?: "left" | "right";
}) {
  const { visit } = p;
  const hasBody = visit.checklist !== null || visit.events.length > 0;
  const title = (
    <Group gap="xs" mih={20} wrap="nowrap">
      {visit.group && <StepGroupIcon group={visit.group} />}
      <Text fw={600} size="sm">
        {visit.label}
      </Text>
      <Group c="dimmed" gap="xxs" ml="auto" wrap="nowrap">
        {p.completed && visit.completedAt && <Text size="xs">{relative(visit.completedAt)}</Text>}
        {hasBody && <Box lh={0}>{p.expanded ? <ChevronDown size={14} /> : <ChevronRight size={14} />}</Box>}
      </Group>
    </Group>
  );
  return (
    <Timeline.Item
      __active={p.__active}
      __align={p.__align}
      __lineActive={p.__lineActive}
      bullet={p.completed ? <CheckCheck size={12} strokeWidth={2.5} /> : <CurrentBullet status={p.status} />}
      title={
        hasBody ? (
          <UnstyledButton aria-expanded={p.expanded} onClick={p.onToggle} w="100%">
            {title}
          </UnstyledButton>
        ) : (
          title
        )
      }
    >
      {p.expanded && visit.checklist && (
        <Stack gap="xs" mt="xs">
          <SectionHeader>Checklist</SectionHeader>
          <ChecklistItems items={visit.checklist} stepId={visit.stepId} />
        </Stack>
      )}
    </Timeline.Item>
  );
}

/// Resolves a step id to its agent label (the raw id for an undeclared step).
type StepLabel = (stepId: string) => string;

/// Resolves upload-id refs to the run's attachments, ready to render.
export type AttachmentsFor = (refs: ObjectId[]) => ResolvedAttachment[];

/// One metadata field — its key as a quiet caption over the (possibly linked) value; an object value
/// unfolds one level into sub-fields on a muted card (their own nested objects stay compact JSON).
/// Deliberately lighter than the uppercase section headers, and keys keep their natural casing
/// (TRIAGECOMPLETE is unreadable).
export function MetadataField(p: { field: MetadataItem }) {
  const { field } = p;
  return (
    <MetaRow label={field.key}>
      {field.rows ? (
        <Paper bg={MUTED_BG} p="sm" radius="md" withBorder>
          <Stack gap="xs">
            {field.rows.map((row) => (
              <MetaRow key={row.key} label={row.key}>
                <Text size="sm">
                  <MetadataValue value={row.value} />
                </Text>
              </MetaRow>
            ))}
          </Stack>
        </Paper>
      ) : (
        <Text size="sm">
          <MetadataValue value={field.value} />
        </Text>
      )}
    </MetaRow>
  );
}

/// A request's key/value data as columns of fields — each a quiet caption over its value, as the run's metadata.
function DetailsGrid(p: { data: Record<string, unknown> }) {
  const rows = metadataRows(p.data);
  return (
    <SimpleGrid cols={{ base: 2, sm: 3 }} spacing="md" verticalSpacing="sm">
      {rows.map((row) => (
        <MetaRow key={row.key} label={row.key}>
          <Text className={classes.detailValue} lineClamp={3} size="sm">
            <MetadataValue value={row.value} />
          </Text>
        </MetaRow>
      ))}
    </SimpleGrid>
  );
}

/// A quiet caption over its content — the metadata field shape at both levels.
function MetaRow(p: { label: string; children: ReactNode }) {
  return (
    <Stack gap="xxs">
      <Text c="dimmed" size="xs">
        {p.label}
      </Text>
      {p.children}
    </Stack>
  );
}

type RequestSectionProps = DependenciesOf<ApplicationGraph, "useRequestViewModel"> & {
  request: RequestDetail;
  live: boolean;
  answerTag: string | null;
  attachmentsFor: AttachmentsFor;
};

export const RequestSection = injectComponent(InternalRequestSection, ApplicationGraph);

/// The open request in the Inbox's panel — the brief and the decision controls, answerable in place (the panel's
/// header names it and when it came). Once answered — here, or by someone else while on screen — it stays put for
/// closure: the controls disabled behind a "Submitted" / "Answered by" / "Declined by" tag. Mounted per request (keyed on its id)
/// so the form state is one request's.
function InternalRequestSection(p: RequestSectionProps) {
  const { request } = p;
  const vm = p.useRequestViewModel(request);
  // A request the run no longer lists that nobody answered was resolved otherwise (a stop, a timeout) —
  // nothing to hold for closure, and it must not stay answerable.
  if (!p.live && !vm.submitted && !p.answerTag) {
    return null;
  }
  // `answerTag` (events) and `live` (run) land from separate refetches — either settles the card.
  const settled = vm.submitted != null || !p.live || p.answerTag != null;
  const answeredElsewhere = !vm.submitted && !p.live && p.answerTag != null;
  return (
    <Stack gap="md">
      {(vm.submitted || answeredElsewhere) && (
        <Group gap="xs">
          {vm.submitted && (
            <Badge color={vm.submitted.color} leftSection={<Check size={12} />} size="sm" tt="none" variant="light">
              {vm.submitted.label}
            </Badge>
          )}
          {answeredElsewhere && (
            <Badge color="gray" leftSection={<CircleUser size={12} />} size="sm" tt="none" variant="light">
              {p.answerTag}
            </Badge>
          )}
        </Group>
      )}
      <Fieldset disabled={settled} p={0} variant="unstyled">
        <Stack gap="md">
          <RequestBrief attachmentsFor={p.attachmentsFor} payload={request.payload} />
          <Controls settled={settled} vm={vm} />
        </Stack>
      </Fieldset>
    </Stack>
  );
}

/// The run page's pointer to its open request — the handoff callout saying what waits, and a link to answer it in
/// the project's Inbox.
function PendingRequest(p: { noun: string; href: string }) {
  return (
    <Paper bg={MUTED_BG} className={classes.handoff} p="md" radius="md" shadow="xs" withBorder>
      <Group gap="md" justify="space-between">
        <Group gap="xs" wrap="nowrap">
          <Dot color={statusColor("WAITING")} />
          <Text fw={600} size="sm">
            This run has a pending {p.noun}.
          </Text>
        </Group>
        <Button component={Link} href={p.href} rightSection={<ArrowRight size={14} />} size="xs" variant="default">
          Answer in Inbox
        </Button>
      </Group>
    </Paper>
  );
}

/// One area of the run — its text as Markdown, then its data fields, its file preview cards and its
/// remaining files as links.
function AreaSection(p: { area: RunArea }) {
  const { area } = p;
  const body = (
    <Stack gap="sm">
      {area.text &&
        (area.document ? (
          <Paper bd={SHEET_BORDER} bg={SHEET_BG} p="md" radius="md">
            <MarkdownDocument>{area.text}</MarkdownDocument>
          </Paper>
        ) : (
          <Typography className={markdownClasses.markdown}>
            <Markdown>{area.text}</Markdown>
          </Typography>
        ))}
      {area.data.map((field) => (
        <MetadataField field={field} key={field.key} />
      ))}
      <Attachments attachments={area.previews} />
      {area.files.length > 0 && <AreaFiles files={area.files} />}
    </Stack>
  );
  return (
    <Stack gap="sm">
      <SectionHeader>{area.title}</SectionHeader>
      {body}
    </Stack>
  );
}

/// An area's files — new-tab links behind a file glyph, a report opening the report modal (the label alone
/// while its signed URL is still minting; marked unavailable once the resolve has failed).
function AreaFiles(p: { files: RunFile[] }) {
  const [report, setReport] = useState<RunFile | null>(null);
  return (
    <Stack gap="sm">
      {p.files.map((f) => (
        <Group c="dimmed" gap="xxs" key={f.uploadId} wrap="nowrap">
          <FileText size={14} />
          <AreaFileLink file={f} onReport={setReport} />
        </Group>
      ))}
      <ReportModal onClose={() => setReport(null)} title={report?.label ?? ""} uploadId={report?.uploadId ?? null} />
    </Stack>
  );
}

/// One file row's label: a report button, a new-tab link, or plain text while it has no URL.
function AreaFileLink(p: { file: RunFile; onReport: (f: RunFile) => void }) {
  const f = p.file;
  if (!f.url) {
    return (
      <Text flex={1} size="sm" truncate>
        {f.unavailable ? `${f.label} (unavailable)` : f.label}
      </Text>
    );
  }
  if (f.report) {
    return (
      <Anchor component="button" onClick={() => p.onReport(f)} size="sm" truncate>
        {f.label}
      </Anchor>
    );
  }
  return (
    <>
      <Anchor href={f.url} size="sm" target="_blank" truncate>
        {f.label}
      </Anchor>
      <ArrowUpRight size={12} />
    </>
  );
}

/// One event in a visit's log — its title line (what, by whom, when) over the full context.
/// `__active`/`__lineActive`/`__align` are injected by `Timeline` and forwarded on.
function HistoryItem(p: {
  event: EventRow;
  attachmentsFor: AttachmentsFor;
  stepLabel: StepLabel;
  __active?: boolean;
  __lineActive?: boolean;
  __align?: "left" | "right";
}) {
  const { event } = p;
  // A human-sourced event (a decision, an answer, a submitted note) gets a person icon, so the human's
  // moments in the session timeline stand apart from the agent/system glyphs.
  const Icon = event.source === "HUMAN" ? CircleUser : EVENT_ICONS[event.eventType];
  return (
    <Timeline.Item
      __active={p.__active}
      __align={p.__align}
      __lineActive={p.__lineActive}
      bullet={<Icon size={10} strokeWidth={2} />}
      className={classes.logItem}
      color="gray.4"
      title={
        <Group gap="xxs" wrap="nowrap">
          <Text c="dimmed" size="xs">
            {eventTone(event.payload)} by{" "}
            <Text c="var(--mantine-color-text)" component="span" fw={500} inherit>
              {eventActor(event)}
            </Text>
          </Text>
          <Text c="dimmed" size="xs">
            {relative(event.timestamp.toString())}
          </Text>
        </Group>
      }
    >
      <EventDetail attachmentsFor={p.attachmentsFor} event={event} stepLabel={p.stepLabel} />
    </Timeline.Item>
  );
}

/// The full context for an expanded history event (read-only — no decision controls).
function EventDetail(p: { event: EventRow; attachmentsFor: AttachmentsFor; stepLabel: StepLabel }) {
  const { payload } = p.event;
  switch (payload.type) {
    case "ApprovalRequested":
    case "ElicitationRequested":
      return (
        <Paper bg="var(--mantine-color-body)" mt="xxs" p="md" radius="md" withBorder>
          <RequestBrief attachmentsFor={p.attachmentsFor} payload={payload} />
        </Paper>
      );
    case "ApprovalDecided":
      return (
        <Stack gap="xs" mt="xxs">
          <Group gap="xs">
            <Badge color={outcomeTone(payload.outcome.type).color} size="sm" tt="none" variant="light">
              {payload.outcome.type}
            </Badge>
            {payload.outcome.reasonCode && (
              <Badge color="gray" size="sm" tt="none" variant="light">
                {payload.outcome.reasonCode}
              </Badge>
            )}
          </Group>
          {payload.outcome.note && <Text size="sm">{payload.outcome.note}</Text>}
        </Stack>
      );
    case "ElicitationProvided": {
      const { answers, refs } = providedParts(payload);
      return (
        <Stack gap="sm" mt="xxs">
          {Object.keys(answers).length > 0 && <KvTable data={answers} />}
          {refs.length > 0 && <Attachments attachments={p.attachmentsFor(refs)} />}
        </Stack>
      );
    }
    case "ElicitationDeclined":
      return payload.note ? <MessageCard message={payload.note} mt /> : null;
    case "Note":
      return <MessageCard message={payload.message} mt />;
    case "ExceptionRaised":
      return <MessageCard message={payload.message} mt tone="red" />;
    case "Action":
      return <SummaryLine text={payload.description} />;
    case "RunCreated":
      return <SummaryLine text={`Started in ${p.stepLabel(payload.initialStepId)}`} />;
    case "Assignment":
      return <SummaryLine text={`Assigned to ${payload.assigneeId}`} />;
    case "Timeout":
      return <SummaryLine text={`Timed out in ${p.stepLabel(payload.stepId)}`} />;
    case "RunStopped":
      // The tone title already names the outcome; the detail adds the where and/or the why.
      return payload.reason ? (
        <MessageCard message={payload.reason} mt />
      ) : payload.stepId ? (
        <SummaryLine text={`Stopped in ${p.stepLabel(payload.stepId)}`} />
      ) : null;
    case "RunsStarted":
      return <SummaryLine text={runsStartedText(payload)} />;
    case "RunsJoined":
      return <SummaryLine text={runsJoinedText(payload)} />;
    case "ResultsPublished":
      return <SummaryLine text={resultsPublishedText(payload)} />;
    default:
      return assertNever(payload);
  }
}

/// A provided event for display: the answers minus the file ones (those render as attachment cards
/// off `addAttachments` instead), plus the attachment refs.
function providedParts(payload: ElicitationProvided): { answers: Record<string, unknown>; refs: ObjectId[] } {
  // `unknown` so `.has()` accepts unnarrowed values below without a cast.
  const uploadIds = new Set<unknown>(payload.addAttachments.map((a) => a.uploadId));

  /// True when `e` is an `{uploadId}` ref into this event's attachments.
  function isAttachmentRef(e: unknown): boolean {
    if (typeof e !== "object" || e === null || !("uploadId" in e)) {
      return false;
    }
    return uploadIds.has(e.uploadId);
  }

  /// A file answer is a non-empty array of attachment refs.
  function isFileAnswer(v: unknown): boolean {
    return Array.isArray(v) && v.length > 0 && v.every(isAttachmentRef);
  }
  return {
    answers: R.pickBy(payload.answers, (v) => !isFileAnswer(v)),
    refs: payload.addAttachments.map((a) => a.uploadId),
  };
}

/// The line for a call event: how many runs the agent started, and of which other agent.
function runsStartedText(payload: RunsStarted): string {
  const count = payload.runIds.length;
  const started = `Started ${count} ${count === 1 ? "run" : "runs"} of ${payload.agentName}`;
  return payload.joinStrategy ? `${started} and waits ${waitText(payload.joinStrategy)}` : started;
}

/// The line for a publish: how many files went to the Results page, by name.
function resultsPublishedText(payload: ResultsPublished): string {
  const count = payload.files.length;
  return `Published ${count} ${count === 1 ? "result" : "results"}: ${payload.files.map((f) => f.label).join(", ")}`;
}

/// How a call waits, as the tail of "… and waits".
function waitText(strategy: JoinStrategy): string {
  switch (strategy) {
    case "ALL":
      return "for all of them";
    case "ALL_SUCCESSFUL":
      return "for all of them to succeed";
    case "ANY_SUCCESSFUL":
      return "for the first to succeed";
    default:
      return assertNever(strategy);
  }
}

/// The line for a join event: how many runs finished, and how many succeeded.
function runsJoinedText(payload: RunsJoined): string {
  const count = payload.results.length;
  const done = payload.results.filter((r) => r.status === "DONE" && r.group !== "FAILED").length;
  return `${count} ${count === 1 ? "run" : "runs"} finished: ${done} done, ${count - done} failed`;
}

/// A request's review material — its images as a gallery on top, then its Markdown summary, the agent's key/value
/// context, the agent recommendation (approvals), and any other files.
function RequestBrief(p: { payload: Payload; attachmentsFor: AttachmentsFor }) {
  const { payload } = p;
  if (payload.type !== "ApprovalRequested" && payload.type !== "ElicitationRequested") {
    return null;
  }
  const attachments = p.attachmentsFor(payload.attachments);
  const images = attachments.filter(isImage);
  const files = attachments.filter((a) => !isImage(a));
  const hasDetails = Object.keys(payload.keyValueContext).length > 0;
  return (
    <Stack gap="sm">
      <ImageGallery attachments={images} />
      {/* One box: the agent's data for the request in columns on top (when it gave any), the description under it. */}
      <Paper bd={SHEET_BORDER} bg={SHEET_BG} p="md" radius="md">
        {hasDetails && (
          <>
            <DetailsGrid data={payload.keyValueContext} />
            <Divider color={HAIRLINE} my="md" />
          </>
        )}
        {/* A long description folds to its opening, so the answer stays near — no second scroll. */}
        <MarkdownDocument fold>{payload.summary}</MarkdownDocument>
      </Paper>
      {payload.type === "ApprovalRequested" && payload.recommendation && (
        <BriefFold label="Agent recommendation" note={recommendationSummary(payload.recommendation)}>
          <ApprovalRecommendation recommendation={payload.recommendation} />
        </BriefFold>
      )}
      <Attachments attachments={files} />
    </Stack>
  );
}

/// A supporting detail under the description (the agent's recommendation) — labelled and folded, not the request
/// itself; `note` sums it up beside the label while closed.
function BriefFold(p: { label: string; note?: string; children: ReactNode }) {
  return (
    <Accordion chevronPosition="left" classNames={{ item: classes.contextItem }} variant="contained">
      {/* White like the request box, open or closed, so opening it doesn't change its colour. */}
      <Accordion.Item bg={SHEET_BG} value="fold">
        <Accordion.Control>
          <Group gap="xs" wrap="nowrap">
            <Text fw={500} size="sm">
              {p.label}
            </Text>
            {p.note && (
              <Text c="dimmed" size="sm" truncate>
                {p.note}
              </Text>
            )}
          </Group>
        </Accordion.Control>
        <Accordion.Panel>{p.children}</Accordion.Panel>
      </Accordion.Item>
    </Accordion>
  );
}

/// Decision affordances for an open request — approve/reject for an approval, the answer form for an
/// elicitation. Once settled (answered here or elsewhere) the inputs stay, disabled by the enclosing
/// fieldset, and the action buttons go.
function Controls(p: { vm: RequestVM; settled: boolean }) {
  const { vm } = p;
  return (
    <Stack gap="md">
      {vm.error && (
        <Text c="red" size="sm">
          {vm.error.message}
        </Text>
      )}
      {vm.isElicitation ? (
        <form noValidate onSubmit={vm.submit}>
          <Stack gap="lg">
            {vm.fields.map((f) => (
              <FieldInput field={f} key={f.id} vm={vm} />
            ))}
            {!p.settled && <ElicitationActions vm={vm} />}
          </Stack>
        </form>
      ) : (
        <ApprovalDecision settled={p.settled} vm={vm} />
      )}
    </Stack>
  );
}

/// Elicitation actions — Submit and Decline; Decline opens a confirm with an optional note for the agent.
function ElicitationActions(p: { vm: RequestVM }) {
  const { vm } = p;
  if (vm.declining) {
    return <DeclineConfirm vm={vm} />;
  }
  return (
    <Group gap="xs">
      <Button disabled={vm.uploading} leftSection={<Check size={14} />} loading={vm.deciding} type="submit">
        Submit
      </Button>
      <Button
        disabled={vm.deciding}
        leftSection={
          <Box c="red" component="span" lh={0}>
            <X size={14} />
          </Box>
        }
        onClick={vm.startDecline}
        variant="default"
      >
        Decline
      </Button>
    </Group>
  );
}

/// The decline confirm: an optional note, Confirm and Cancel, scrolled into view and focused when it opens.
function DeclineConfirm(p: { vm: RequestVM }) {
  const { vm } = p;
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    ref.current?.scrollIntoView({ behavior: "smooth", block: "nearest" });
  }, []);
  return (
    <Stack gap="sm" ref={ref}>
      <Textarea
        {...vm.note.getInputProps()}
        autoFocus
        autosize
        label="Note for the agent"
        minRows={2}
        placeholder="Optional: say how it was done instead"
      />
      <Group gap="xs">
        <Button loading={vm.deciding} onClick={vm.confirmDecline}>
          Confirm decline
        </Button>
        <Button disabled={vm.deciding} onClick={vm.cancel} variant="default">
          Cancel
        </Button>
      </Group>
    </Stack>
  );
}

/// Approval decision affordances — one-click Approve/Reject with an optional note, plus a "More" menu
/// that opens a focused, required-note confirm for edit-&-approve / request-more-info.
function ApprovalDecision(p: { vm: RequestVM; settled: boolean }) {
  const { vm } = p;
  if (vm.pendingCopy) {
    return (
      <Stack gap="sm">
        <Textarea
          {...vm.note.getInputProps()}
          autosize
          label={vm.pendingCopy.noteLabel}
          minRows={2}
          placeholder={vm.pendingCopy.notePlaceholder}
          withAsterisk
        />
        <Group gap="xs">
          <Button loading={vm.deciding} onClick={vm.confirm}>
            {vm.pendingCopy.confirmLabel}
          </Button>
          <Button disabled={vm.deciding} onClick={vm.cancel} variant="default">
            Cancel
          </Button>
        </Group>
      </Stack>
    );
  }
  return (
    <Stack gap="sm">
      <Textarea
        {...vm.note.getInputProps()}
        autosize
        label="Note"
        minRows={2}
        placeholder="Add an optional note for the agent"
      />
      {!p.settled && (
        <Group gap="xs">
          <Button leftSection={<Check size={14} />} loading={vm.deciding} onClick={vm.approve}>
            Approve
          </Button>
          <Button
            leftSection={
              <Box c="red" component="span" lh={0}>
                <X size={14} />
              </Box>
            }
            loading={vm.deciding}
            onClick={vm.reject}
            variant="default"
          >
            Reject
          </Button>
          <Menu position="bottom-start" shadow="md">
            <Menu.Target>
              <Button color="gray" rightSection={<ChevronDown size={14} />} variant="subtle">
                More
              </Button>
            </Menu.Target>
            <Menu.Dropdown>
              <Menu.Item
                leftSection={<Pencil size={16} strokeWidth={1.5} />}
                onClick={() => vm.selectOutcome("EDIT_AND_APPROVE")}
              >
                Edit & approve
              </Menu.Item>
              <Menu.Item
                leftSection={<MessageCircleQuestion size={16} strokeWidth={1.5} />}
                onClick={() => vm.selectOutcome("REQUEST_MORE_INFO")}
              >
                Request more info
              </Menu.Item>
            </Menu.Dropdown>
          </Menu>
        </Group>
      )}
    </Stack>
  );
}

/// A dimmed one-line detail under a timeline title.
function SummaryLine(p: { text: string }) {
  return (
    <Text c="dimmed" mt="xxs" size="sm">
      {p.text}
    </Text>
  );
}

/// A bordered message card — notes and exceptions.
function MessageCard(p: { message: string; tone?: "red"; mt?: boolean }) {
  return (
    <Paper bg="var(--mantine-color-body)" mt={p.mt ? 6 : undefined} p="sm" radius="md" withBorder>
      <Text c={p.tone} size="sm">
        {p.message}
      </Text>
    </Paper>
  );
}

/// Key/value rows — submitted answers — in a rounded bordered frame.
function KvTable(p: { data: Record<string, unknown> }) {
  const rows = metadataRows(p.data);
  const table = (
    <Table variant="vertical">
      <Table.Tbody>
        {rows.map((row) => (
          <Table.Tr key={row.key}>
            <Table.Th w={150}>{row.key}</Table.Th>
            <Table.Td>
              <MetadataValue value={row.value} />
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
  return <TableFrame>{table}</TableFrame>;
}
