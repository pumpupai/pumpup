import type { MantineColor } from "@mantine/core";
import {
  Activity,
  AlertTriangle,
  Bot,
  CalendarClock,
  ClipboardList,
  Clock,
  FilePlus2,
  FileText,
  Gavel,
  GitMerge,
  Lock,
  MessageCircleQuestion,
  MessageCircleX,
  MessageSquare,
  Play,
  Reply,
  Stamp,
  UserRound,
  Webhook,
  Workflow,
} from "lucide-react";
import type { ComponentType } from "react";
import * as R from "remeda";
import { assertNever } from "@/common/utils";
import type { ObjectId } from "@/rpc/runtime";
import type {
  Actor,
  EventListInput,
  EventRow,
  EventType,
  Join,
  Origin,
  OutcomeType,
  Payload,
  RunData,
  RunRow,
  Status,
  Step,
  StepGroup,
} from "@/rpc/types";
import { relative } from "@/ui/common/time";

/// Shared display + filtering helpers for a session (run) across the Inbox / Board / List views.

/// `events.list` input scoped to a run (and/or agent) — the newest page, no type/source/date
/// filters. Drives the session thread; the page cap lives in one place.
export function recentEventsInput(scope: { agentId?: ObjectId; runId?: ObjectId }): EventListInput {
  return {
    projectId: null,
    agentId: scope.agentId ?? null,
    runId: scope.runId ?? null,
    types: [],
    source: null,
    from: null,
    to: null,
    page: 0,
    pageSize: 200,
  };
}

/// A session card/row across the Inbox / Board / List. The BE now derives status, step, and the
/// waiting clock onto the run row, so a summary is just the run row.
export type SessionSummary = RunRow;

/// The session's clock instant — when it started waiting on a human, else when it was created.
export function sessionTime(session: SessionSummary): RunRow["waitingSince"] {
  return session.waitingSince ?? session.createdAt;
}

/// Sessions newest-first by their clock (waiting time, else creation).
export function sortSessions(runs: RunRow[]): SessionSummary[] {
  return R.sortBy(runs, [(t) => sessionTime(t)?.epochMilliseconds ?? 0, "desc"]);
}

/// Sessions per status, every status present (0 when none).
export function statusCounts(sessions: SessionSummary[]): Record<Status, number> {
  return { WAITING: 0, RUNNING: 0, DONE: 0, CANCELLED: 0, ERROR: 0, ...R.countBy(sessions, (s) => s.status) };
}

/// Statuses in order of who needs a look first — a person, then a failure, then live work, then the closed.
const ATTENTION_ORDER: Status[] = ["WAITING", "ERROR", "RUNNING", "CANCELLED", "DONE"];

/// The word for a status in a count line ("12 failed").
const COUNT_WORD: Record<Status, string> = {
  WAITING: "waiting",
  ERROR: "failed",
  RUNNING: "running",
  CANCELLED: "stopped",
  DONE: "done",
};

/// Sessions in attention order, then newest-first by their clock.
export function sortByAttention(runs: RunRow[]): SessionSummary[] {
  return R.sortBy(runs, (s) => ATTENTION_ORDER.indexOf(s.status), [
    (s) => sessionTime(s)?.epochMilliseconds ?? 0,
    "desc",
  ]);
}

/// One line of counts for a run's started runs: while it waits, how many of the waited runs have finished
/// ("8 of 10 finished"); otherwise every status present, in attention order ("480 done · 12 failed").
export function startedRunsSummary(runs: RunRow[], join: Join | null): string {
  if (join) {
    const finished = runs.filter((r) => join.runIds.includes(r.id) && !isLive(r.status)).length;
    return `${finished} of ${join.runIds.length} finished`;
  }
  const counts = statusCounts(runs);
  return ATTENTION_ORDER.filter((s) => counts[s] > 0)
    .map((s) => `${counts[s]} ${COUNT_WORD[s]}`)
    .join(" · ");
}

/// One column per declared step, in the agent's order, holding the sessions currently in it —
/// terminal steps included, so a closed session sits in its last step rather than vanishing. The Board,
/// the List and the stage strip all group this way.
export type StepColumn = {
  id: string;
  name: string;
  color: MantineColor;
  group: StepGroup;
  /// The step's checklist template — the Board header's hover hint.
  checklist: string[];
  cards: SessionSummary[];
};

export function stepColumns(steps: Step[], sessions: SessionSummary[]): StepColumn[] {
  const byStep = R.groupBy(sessions, (s) => s.currentStepId);
  return steps.map((s) => ({
    id: s.id,
    name: s.label,
    color: groupColor(s.group),
    group: s.group,
    checklist: s.checklist,
    cards: byStep[s.id] ?? [],
  }));
}

/// Whether a run has published anything — Output text, data or files. Working data and a DONE status
/// are not output.
export function hasOutput(output: RunData): boolean {
  return output.text.trim() !== "" || Object.keys(output.data).length > 0 || output.files.length > 0;
}

/// One glyph per event type — the single icon source for the log bullets and the to-do header.
export const EVENT_ICONS: Record<EventType, ComponentType<{ size?: number; strokeWidth?: number }>> = {
  RUN_CREATED: FilePlus2,
  APPROVAL_REQUESTED: Gavel,
  APPROVAL_DECIDED: Stamp,
  ELICITATION_REQUESTED: MessageCircleQuestion,
  ELICITATION_PROVIDED: Reply,
  ELICITATION_DECLINED: MessageCircleX,
  ACTION: Activity,
  EXCEPTION: AlertTriangle,
  NOTE: MessageSquare,
  TIMEOUT: Clock,
  ASSIGNMENT: UserRound,
  RUN_STOPPED: Lock,
  RUNS_STARTED: Workflow,
  RUNS_JOINED: GitMerge,
  RESULTS_PUBLISHED: FileText,
};

/// Badge colour per session status — a red-leaning orange awaiting human input, blue running, quiet gray for the
/// deliberate stops (done, cancelled), red errored.
const STATUS_COLOR: Record<Status, MantineColor> = {
  WAITING: "orange",
  RUNNING: "blue",
  DONE: "gray",
  CANCELLED: "gray",
  ERROR: "red",
};
/// An approval outcome as people read it — the agent's suggestion on a card and in the open request.
export const OUTCOME_LABEL: Record<OutcomeType, string> = {
  APPROVE: "Approve",
  REJECT: "Reject",
  EDIT_AND_APPROVE: "Edit & approve",
  REQUEST_MORE_INFO: "More info",
  ESCALATE: "Escalate",
};

export function statusColor(status: Status): MantineColor {
  return STATUS_COLOR[status];
}

/// Humanised actor for a "by"/provenance attribution — the one vocabulary for checklist provenance
/// and history rows (PLATFORM reads "System" to users).
export function actorLabel(actor: Actor): string {
  switch (actor) {
    case "AGENT":
      return "Agent";
    case "HUMAN":
      return "Human";
    case "PLATFORM":
      return "System";
    default:
      return assertNever(actor);
  }
}

/// Human label per session status.
const STATUS_LABEL: Record<Status, string> = {
  WAITING: "Waiting",
  RUNNING: "Running",
  DONE: "Done",
  CANCELLED: "Stopped",
  ERROR: "Error",
};
export function statusLabel(status: Status): string {
  return STATUS_LABEL[status];
}

/// Human label per run origin — how the run was started, as the tail of a "Started …" sentence.
const ORIGIN_LABEL: Record<Origin["type"], string> = {
  ManualOrigin: "manually",
  ScheduleOrigin: "on schedule",
  WebhookOrigin: "by webhook",
  AgentOrigin: "by an agent",
  FormOrigin: "from a form",
};

/// One glyph per run origin — the provenance strip's leading icon.
export const ORIGIN_ICONS: Record<Origin["type"], ComponentType<{ size?: number }>> = {
  ManualOrigin: Play,
  ScheduleOrigin: CalendarClock,
  WebhookOrigin: Webhook,
  AgentOrigin: Bot,
  FormOrigin: ClipboardList,
};

/// The provenance sentence after "Started" — "manually · 3h ago". The origin is the run's; the
/// clock comes from its RunCreated event (absent once it pages out of the thread). No actor: the BE
/// mints RunCreated PLATFORM-sourced, so `actorName` is never set for it.
export function startedLabel(origin: Origin, created: EventRow | null): string {
  const label = origin.type === "FormOrigin" && origin.publicLink ? "from a public form" : ORIGIN_LABEL[origin.type];
  return `${label}${startedAt(created)}`;
}

/// " · 3h ago" from the run's RunCreated event; "" without one.
export function startedAt(created: EventRow | null): string {
  return created ? ` · ${relative(created.timestamp)}` : "";
}

/// The status partition every run surface agrees on: live runs can be stopped; halted ones (parked
/// with a stop reason) can be resumed.
export function isLive(status: Status): boolean {
  return status === "RUNNING" || status === "WAITING";
}

export function isHalted(status: Status): boolean {
  return status === "CANCELLED" || status === "ERROR";
}

/// Colour per step group — the board semantics: quiet gray before work starts, blue while it's
/// in hand, green done, red failed. Two steps in one group share a colour by design.
const GROUP_COLOR: Record<StepGroup, MantineColor> = {
  READY: "gray",
  IN_PROGRESS: "blue",
  COMPLETE: "green",
  FAILED: "red",
};

/// Chip/rule/glyph colour for a step — its group's colour; gray for a step the agent no longer
/// declares.
export function groupColor(group: StepGroup | null): MantineColor {
  return group ? GROUP_COLOR[group] : "gray";
}

/// The Board column's top rule per step group — the mock's muted tones (the group colours themselves are
/// too loud as a full-width rule on the warm paper); in dark mode, the group colour's deep shade.
const GROUP_RULE: Record<StepGroup, string> = {
  READY: "light-dark(#a8aaa2, var(--mantine-color-dark-3))",
  IN_PROGRESS: "light-dark(#6286b4, var(--mantine-color-blue-8))",
  COMPLETE: "light-dark(#609464, var(--mantine-color-green-8))",
  FAILED: "light-dark(#b36761, var(--mantine-color-red-8))",
};
export function groupRule(group: StepGroup): string {
  return GROUP_RULE[group];
}

/// Resolve a step id against the agent's declared steps — display label + colour. An unknown id
/// falls back to the raw id (a stale run vs a freshly edited graph) rather than blanking.
export function stepDisplay(steps: Step[] | undefined, stepId: string): { label: string; color: MantineColor } {
  const step = steps?.find((s) => s.id === stepId);
  return { label: step?.label ?? stepId, color: groupColor(step?.group ?? null) };
}

/// What an open request asks for, as a noun in a sentence — "This run has a pending approval".
export function requestNoun(payload: Payload): string {
  return payload.type === "ApprovalRequested" ? "approval" : "information request";
}

/// Title for an event, by payload arm (the icon comes from EVENT_ICONS by event type; the bullet
/// colour is the theme gray, the log timeline's).
export function eventTone(payload: Payload): string {
  switch (payload.type) {
    case "RunCreated":
      return "Run created";
    case "ApprovalRequested":
      return "Approval requested";
    case "ElicitationRequested":
      return "Input requested";
    case "ApprovalDecided":
      return outcomeTone(payload.outcome.type).title;
    case "ElicitationProvided":
      return "Input provided";
    case "ElicitationDeclined":
      return "Input declined";
    case "Assignment":
      return "Assigned";
    case "Note":
      return payload.notifyMembers ? "Note sent" : "Note added";
    case "ExceptionRaised":
      return "Exception raised";
    case "Action":
      return "Action";
    case "Timeout":
      return "Timed out";
    case "RunStopped":
      return stopTone(payload.status).title;
    case "RunsStarted":
      return "Runs started";
    case "RunsJoined":
      return "Runs finished";
    case "ResultsPublished":
      return "Results published";
    default:
      return assertNever(payload);
  }
}

/// Colour + title per stop status — the one RUN_STOPPED event covers done, cancelled, and errored;
/// the colour is the halt banner's (cancelled / errored).
export function stopTone(status: Status): { color: string; title: string } {
  switch (status) {
    case "DONE":
      return { color: "gray", title: "Run closed" };
    case "CANCELLED":
      return { color: "gray", title: "Run stopped" };
    case "ERROR":
      return { color: "red", title: "Run errored" };
    case "RUNNING":
    case "WAITING":
      // A stop event never carries a live status; arms exist for type-completeness only.
      return { color: "gray", title: "Run stopped" };
    default:
      return assertNever(status);
  }
}

/// Colour + title for a decision outcome — all five outcomes, so ESCALATE / REQUEST_MORE_INFO /
/// EDIT_AND_APPROVE don't get mislabelled green "Approved".
export function outcomeTone(outcome: OutcomeType): { color: string; title: string } {
  switch (outcome) {
    case "APPROVE":
      return { color: "green", title: "Approved" };
    case "EDIT_AND_APPROVE":
      return { color: "teal", title: "Edited & approved" };
    case "REJECT":
      return { color: "red", title: "Rejected" };
    case "ESCALATE":
      return { color: "orange", title: "Escalated" };
    case "REQUEST_MORE_INFO":
      return { color: "yellow", title: "More info requested" };
    default:
      return assertNever(outcome);
  }
}

/// The "by" attribution — the BE-resolved actor name where the row carries one, else the actor type.
export function eventActor(event: EventRow): string {
  return event.actorName ?? actorLabel(event.source);
}
