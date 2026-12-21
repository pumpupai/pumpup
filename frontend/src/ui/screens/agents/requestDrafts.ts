import type { ObjectId } from "@/rpc/runtime";

/// An unsent answer to one request — the elicitation form values and the outcome note.
export type RequestDraft = { values: Record<string, unknown>; note: string };

/// Unsent answers by request, kept across remounts (the Inbox List/Gallery toggle, closing the
/// detail, leaving the page) until the answer is sent. In memory only — a reload starts clean.
const drafts = new Map<ObjectId, RequestDraft>();

export function readDraft(requestId: ObjectId): RequestDraft | undefined {
  return drafts.get(requestId);
}

/// Merge a change into the request's draft — the form saves its values, the note field its text.
export function saveDraft(requestId: ObjectId, change: Partial<RequestDraft>) {
  drafts.set(requestId, { values: {}, note: "", ...drafts.get(requestId), ...change });
}

export function clearDraft(requestId: ObjectId) {
  drafts.delete(requestId);
}
