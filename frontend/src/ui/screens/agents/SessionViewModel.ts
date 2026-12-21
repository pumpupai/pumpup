import { keepPreviousData } from "@tanstack/react-query";
import * as R from "remeda";
import { NIL_OBJECT_ID } from "@/common/utils";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useResolvedUploads } from "@/hooks/uploads";
import { mkRunQuestion, useOpenChatWith } from "@/hooks/useOpenChatWith";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import { type ObjectId, objectId } from "@/rpc/runtime";
import type { Attachment, EventRow, RunChecklistItem, RunDetail, StepGroup } from "@/rpc/types";
import { isReport } from "@/ui/common/components/report/reportDisplay";
import { type MetadataItem, metadataFields } from "@/ui/screens/context/metadataDisplay";
import type { ResolvedAttachment } from "./Attachments";
import { actorLabel, isHalted, recentEventsInput, startedAt, startedLabel } from "./sessionDisplay";

/// One visit on the run's path and what happened there; `group` is null for a step the agent no
/// longer declares. The last entry is the current step, so the view derives visit state from the
/// index. `completedAt` is when the run left the step — the next visit's event, or the stop event
/// for a DONE run's last step. `checklist` is the run's frozen snapshot, taken when the step was
/// entered (null when the step has none); `events` is the visit's log, oldest first, the event that
/// transitioned out included.
export type StepVisit = {
  stepId: string;
  label: string;
  group: StepGroup | null;
  completedAt: string | null;
  checklist: RunChecklistItem[] | null;
  events: EventRow[];
};

/// A visit while the path is being folded — the step, when it was entered, and its log so far.
type Visit = { stepId: string; at: EventRow["timestamp"]; events: EventRow[] };

/// One run attachment for the rail — its label joined with its signed URL: null while minting, and
/// `unavailable` once the resolve has failed (a swept upload, a denied read).
export type RunFile = {
  uploadId: ObjectId;
  label: string;
  url: string | null;
  unavailable: boolean;
  report: boolean;
};

/// One area of the run for the rail (output, input or working) — its text (markdown, "" when none), its
/// data fields and its files. `previews` are the files shown as cards (Output only) and `files` the rest, as
/// plain links.
export type RunArea = {
  title: string;
  text: string;
  /// The text reads as a document on the white sheet (Output only), as a request's description does.
  document: boolean;
  data: MetadataItem[];
  previews: ResolvedAttachment[];
  files: RunFile[];
};

export type SessionVM = ReturnType<typeof useSessionViewModel>;

/// One session's live view: its detail (`runs.get` — status, step, the input, working and output areas, the
/// open request id, and the run that started it, if any), the full open request (`hitl.requestDetail` —
/// page-independent, so the to-do never depends on the request still being in the latest events page), and the
/// event thread (`events.list`, `runId`-scoped) bucketed into the run's visits. The open request (≤1, BE-derived)
/// leads as the to-do; the thread minus it is the visits' logs. Mounted only with a real session id.
export function useSessionViewModel(rpc: Rpc, chatComposer: ChatComposer, sessionId: string) {
  const id = objectId(sessionId);
  const runQuery = rpc.runs.get.useQuery({ id });
  const eventsQuery = rpc.events.list.useQuery(recentEventsInput({ runId: id }));

  const detail = runQuery.data ?? null;
  const chat = useOpenChatWith(rpc, chatComposer, detail?.projectId ?? NIL_OBJECT_ID);
  const openRequestId = detail?.openRequests[0]?.requestId ?? null;
  // The request stays on screen after it is answered (the form, disabled, for closure): once the
  // refetch drops it from `openRequests` the query flips to disabled and `keepPreviousData` holds the
  // last loaded request; a newer live request replaces it. `openRequestLive` says whether the run
  // still lists it — a request resolved elsewhere (a stop, another user) must not stay answerable.
  const requestQuery = rpc.hitl.requestDetail.useQuery(
    { id: openRequestId ?? NIL_OBJECT_ID },
    { enabled: openRequestId != null, placeholderData: keepPreviousData },
  );
  const openRequest = requestQuery.data ?? null;
  const openRequestLive = openRequest != null && openRequest.requestId === openRequestId;

  // The agent's step graph resolves step ids to labels/colours (header badge, timeline entries).
  // Usually a cache hit — the agent screens fetch the same key.
  const agentQuery = rpc.agents.get.useQuery({ id: detail?.agentId ?? NIL_OBJECT_ID }, { enabled: detail != null });
  const steps = agentQuery.data?.steps.steps;

  // `events.list` is `_id` desc — newest first. The logs are the whole thread — the open request is
  // in its visit's log as well as leading as the to-do, so a decision never shows without its request.
  const events = eventsQuery.data?.items ?? [];
  const shownRequestId = openRequest?.requestId ?? null;
  // Who answered or declined the request on screen (the newest response citing it — another user, an assistant);
  // null while it is open, or when a stop / timeout resolved it without a response.
  const answer = shownRequestId ? events.find((e) => e.inResponseTo === shownRequestId) : undefined;
  const answerVerb = answer?.payload.type === "ElicitationDeclined" ? "Declined" : "Answered";
  const answerTag = answer ? `${answerVerb} by ${answer.actorName ?? actorLabel(answer.source)}` : null;
  // The RunCreated event carries the provenance the run itself lacks — when it started.
  const created = events.find((e) => e.payload.type === "RunCreated") ?? null;

  // The path the run actually took, with each visit's log — oldest first (the thread is newest-first).
  // RunCreated opens the first visit (its `transitionTo` names the same step — not a second visit);
  // every event is logged in the visit open when it happened, and one carrying a transition closes
  // that visit after being logged. On a branching graph this is the only honest progress: no
  // unvisited steps. Rows before a paged-out RunCreated have no visit and are dropped (known-issues).
  const byId = R.indexBy(steps ?? [], (s) => s.id);
  const path = R.reduce(
    R.reverse(events),
    (path: Visit[], e) => {
      if (e.payload.type === "RunCreated") {
        path.push({ stepId: e.payload.initialStepId, at: e.timestamp, events: [] });
      }
      path.at(-1)?.events.push(e);
      if (e.payload.type !== "RunCreated" && e.transitionTo !== null) {
        path.push({ stepId: e.transitionTo, at: e.timestamp, events: [] });
      }
      return path;
    },
    [],
  );
  const stoppedAt =
    detail?.status === "DONE" ? (events.find((e) => e.payload.type === "RunStopped")?.timestamp ?? null) : null;
  // The BE freezes the step's checklist template on entry; an empty snapshot is no checklist.
  const visits: StepVisit[] = path.map((v, i) => {
    const items = detail?.checklist[v.stepId] ?? [];
    return {
      stepId: v.stepId,
      label: byId[v.stepId]?.label ?? v.stepId,
      group: byId[v.stepId]?.group ?? null,
      completedAt: (path[i + 1]?.at ?? stoppedAt)?.toString() ?? null,
      checklist: items.length > 0 ? items : null,
      events: v.events,
    };
  });

  // A request may refer to a file in any of the three areas, so one resolve covers them all.
  const attachments = detail ? [...detail.output.files, ...detail.input.files, ...detail.working.files] : [];
  const { resolved, failed } = useResolvedUploads(attachments.map((a) => a.uploadId));
  const resolvedById = R.indexBy(resolved, (u) => u.id);
  const labelById = R.indexBy(attachments, (a) => a.uploadId);

  /// An area's files as link rows, joined with their signed URLs.
  function mkFileLinks(files: Attachment[]): RunFile[] {
    return files.map((a) => ({
      uploadId: a.uploadId,
      label: a.label,
      url: resolvedById[a.uploadId]?.url ?? null,
      unavailable: failed.includes(a.uploadId),
      report: isReport(resolvedById[a.uploadId]),
    }));
  }

  // The result leads; an area with nothing in it drops out. An output file with a resolved upload is a
  // preview card, so only the rest (still minting, or unavailable) stay links.
  const areas: RunArea[] = detail
    ? [
        {
          title: "Output",
          text: detail.output.text,
          document: true,
          data: metadataFields(detail.output.data),
          previews: attachmentsFor(detail.output.files.map((a) => a.uploadId)),
          files: mkFileLinks(detail.output.files.filter((a) => !resolvedById[a.uploadId])),
        },
        {
          title: "Input",
          text: detail.input.text,
          document: false,
          data: metadataFields(detail.input.data),
          previews: [],
          files: mkFileLinks(detail.input.files),
        },
        {
          title: "Working context",
          text: "",
          document: false,
          data: metadataFields(detail.working.data),
          previews: [],
          files: mkFileLinks(detail.working.files),
        },
      ].filter((a) => a.text !== "" || a.data.length > 0 || a.previews.length > 0 || a.files.length > 0)
    : [];

  /// The run files behind `refs`, in ref order — a ref still minting (or failed) drops out.
  function attachmentsFor(refs: ObjectId[]): ResolvedAttachment[] {
    return refs.flatMap((id) => {
      const upload = resolvedById[id];
      return upload ? [{ ...upload, label: labelById[id]?.label ?? "Attachment" }] : [];
    });
  }

  return {
    detail,
    visits,
    areas,
    attachmentsFor,
    // The context rail has nothing to show when every area is empty — it drops out entirely.
    showRail: areas.length > 0,
    stepLabel: (stepId: string) => byId[stepId]?.label ?? stepId,
    /// The owner's "Discuss with Assistant"; a member has no chat.
    canChat: chat.canChat,
    /// Opens the project's chat with a question about the run, its name linked.
    discussInChat: (run: RunDetail) =>
      chat.openWith(mkRunQuestion(run.name, routes.run(run.projectId, run.agentId, run.id))),
    openRequest,
    openRequestLive,
    answerTag,
    startedText: detail ? startedLabel(detail.origin, created) : "",
    // A deleted parent has no ref; the header then names only the origin.
    parentLink: detail?.parent
      ? { name: detail.parent.name, href: routes.run(detail.projectId, detail.parent.agentId, detail.parent.id) }
      : null,
    startedAtText: startedAt(created),
    // A halt (cancel / retry exhaustion) — the run parks with a stop reason until resumed.
    halted: detail != null && isHalted(detail.status),
    loading:
      runQuery.isPending ||
      eventsQuery.isPending ||
      (detail != null && agentQuery.isPending) ||
      (openRequestId != null && requestQuery.isPending),
    // Core view gates on run + events + agent (the progress elements need the step graph — without
    // it the main column paints an empty "Progress" frame first); a failed open-request fetch degrades
    // to no to-do (surfaced inline as `requestError`) rather than blanking the session.
    loadError: runQuery.error ?? eventsQuery.error ?? agentQuery.error,
    requestError: openRequestId != null ? requestQuery.error : null,
  };
}
