import { useField, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import * as R from "remeda";
import { assertNever, percent } from "@/common/utils";
import type { Inbox } from "@/models/Inbox";
import type {
  DecideApprovalInput,
  DeclineElicitationInput,
  Field,
  FieldBid,
  OutcomeType,
  Payload,
  ProvideElicitationInput,
  RequestDetail,
} from "@/rpc/types";
import type { RequestService } from "@/services/RequestService";
import {
  dropEmpty,
  emptyValue,
  type FieldForm,
  INLINE_OPTIONS_MAX,
  type Suggestion,
  useFieldUploads,
  validator,
} from "./fieldForm";
import { clearDraft, readDraft, saveDraft } from "./requestDrafts";

/// The agent's suggestion when it fits the control, else the empty value.
function initialValue(field: Field, bid: FieldBid | undefined): unknown {
  return bid && fits(field, bid.value) ? bid.value : emptyValue(field);
}

/// Whether a bid value is one the field's control can hold and show; the agent's bids are unchecked JSON.
/// Empty values never fit, nor do dates and times (the pickers' formats differ from a free bid string) or
/// a FileField (the agent cannot suggest an upload).
function fits(field: Field, value: unknown): boolean {
  if (R.isEmptyish(value)) {
    return false;
  }
  switch (field.type) {
    case "Text":
    case "TextArea":
      return R.isString(value) && (field.maxLength == null || value.length <= field.maxLength);
    case "Number":
      // the submit checks (min/max/integerOnly), so a pre-filled value never fails on the user
      return R.isNumber(value) && validator(field)(value) === null;
    case "Slider":
      // the Slider clamps the thumb it draws but not the form value, so an out-of-range bid would submit unseen
      return R.isNumber(value) && value >= field.min && value <= field.max;
    case "Switch":
      return R.isBoolean(value);
    case "Select":
      return R.isString(value) && field.options.includes(value);
    case "Multiselect":
      return Array.isArray(value) && value.every((v) => R.isString(v) && field.options.includes(v));
    case "DateField":
    case "Time":
    case "DateTime":
    case "FileField":
      return false;
    default:
      return assertNever(field);
  }
}

/// The callout for the agent's bid on a field, when it made one.
function suggestion(field: Field, bid: FieldBid | undefined): Suggestion | undefined {
  if (!bid) {
    return undefined;
  }
  const confidence = bid.confidence != null ? ` with ${percent.format(bid.confidence)} confidence` : "";
  const rationale = bid.rationale ? `: ${bid.rationale}` : ".";
  const prefilled = fits(field, bid.value);
  return {
    lead: prefilled ? "Pre-filled" : "Agent suggests",
    value: prefilled ? null : formatBidValue(bid.value),
    detail: `${confidence}${rationale}`,
    attached: hasInputBox(field),
  };
}

/// Render a bid's unknown-typed value for the suggestion callout.
function formatBidValue(value: unknown): string {
  return Array.isArray(value) ? value.join(", ") : String(value);
}

/// Whether the field's control is a single bordered input box; option cards, Slider, Switch and the
/// file picker are not.
function hasInputBox(field: Field): boolean {
  switch (field.type) {
    case "Select":
    case "Multiselect":
      return field.options.length > INLINE_OPTIONS_MAX;
    case "Slider":
    case "Switch":
    case "FileField":
      return false;
    default:
      return true;
  }
}

/// The fields + agent bids for an elicitation request payload; empty for an approval.
function elicitationParts(payload: Payload): { fields: Field[]; bids: Record<string, FieldBid> } {
  if (payload.type === "ElicitationRequested") {
    return { fields: payload.fields, bids: R.indexBy(payload.recommendation, (b) => b.fieldId) };
  }
  return { fields: [], bids: {} };
}

/// Note-required outcomes opening a focused confirm — a typed subset of generated `OutcomeType` (no ESCALATE: routing unbuilt).
type ExtraOutcome = Extract<OutcomeType, "EDIT_AND_APPROVE" | "REQUEST_MORE_INFO">;

/// Contextual note label / placeholder / confirm-button text for a focused outcome.
type OutcomeCopy = { noteLabel: string; notePlaceholder: string; confirmLabel: string };

const EXTRA_OUTCOME_COPY: Record<ExtraOutcome, OutcomeCopy> = {
  EDIT_AND_APPROVE: {
    noteLabel: "Describe the change",
    notePlaceholder: "Describe the edit for the agent to apply",
    confirmLabel: "Confirm edit & approve",
  },
  REQUEST_MORE_INFO: {
    noteLabel: "What do you need from the agent?",
    notePlaceholder: "Describe what's missing",
    confirmLabel: "Send request",
  },
};

/// Success-toast copy per decided outcome (ESCALATE kept for exhaustiveness — not surfaced in the UI).
function outcomeToast(type: OutcomeType): { message: string; color: string } {
  switch (type) {
    case "APPROVE":
      return { message: "Request approved", color: "green" };
    case "REJECT":
      return { message: "Request rejected", color: "red" };
    case "EDIT_AND_APPROVE":
      return { message: "Edited & approved", color: "teal" };
    case "REQUEST_MORE_INFO":
      return { message: "More info requested", color: "yellow" };
    case "ESCALATE":
      return { message: "Escalated", color: "orange" };
    default:
      return assertNever(type);
  }
}

export type RequestVM = ReturnType<typeof useRequestViewModel>;

/// Response form + write handlers for ONE open request. Field defs come off the request payload;
/// `requestId` identifies it. On success the thread + session lists refetch so the decision/answer
/// lands and the request drops out of "open".
export function useRequestViewModel(inbox: Inbox, requestService: RequestService, request: RequestDetail) {
  const { requestId, runId, payload } = request;
  const { fields, bids } = elicitationParts(payload);
  const suggestions = R.mapToObj(fields, (f) => [f.id, suggestion(f, bids[f.id])]);
  // An unsent answer from an earlier mount of this request (the other Inbox view, a closed detail).
  const draft = readDraft(requestId);

  const form = useForm<Record<string, unknown>>({
    // Seed every field up front so its control stays controlled from the first render (the values are
    // known synchronously off the event payload — no async fetch). The component is freshly mounted
    // per request event, so these initial values always match the request being answered. A draft's
    // values go over the seeds.
    initialValues: { ...R.mapToObj(fields, (f) => [f.id, initialValue(f, bids[f.id])]), ...draft?.values },
    validate: R.mapToObj(fields, (f) => [f.id, validator(f)]),
    // Runs on submit, after validation: drop empty controls ("" / [] / cleared); the rest is what's
    // sent (`0`/`false` are real answers — isEmptyish leaves numbers and booleans alone).
    transformValues: dropEmpty,
    onValuesChange: (values) => saveDraft(requestId, { values }),
  });

  // Free-text note on the Outcome — optional on approve/reject (blank → null). `validate` (required) is
  // only run by `confirm` via `note.validate()`; the quick path never calls it, so it stays optional there.
  const note = useField({
    initialValue: draft?.note ?? "",
    validate: (value) => (value.trim() ? null : "Required"),
    onValueChange: (value) => saveDraft(requestId, { note: value }),
  });
  const noteOrNull = () => note.getValue().trim() || null;
  // The focused outcome whose required-note confirm is open (null = the one-click approve/reject path).
  const [pending, setPending] = useState<ExtraOutcome | null>(null);

  /// The Inbox moves on from this run before the refresh drops it from the waiting list.
  const onSent = () => {
    inbox.answeredHere.value = runId;
  };
  // Set once the answer lands — the form stays on screen, disabled, under this tag for closure.
  const [submitted, setSubmitted] = useState<{ label: string; color: string } | null>(null);
  /// Success, once the service has refreshed the thread + session lists: confirmation toast, form disabled.
  const recordSuccess = (message: string, color: string) => {
    clearDraft(requestId);
    notifications.show({ color, message });
    setSubmitted({ label: message, color });
  };
  const decide = useMutation({
    mutationFn: (input: DecideApprovalInput) => requestService.decide(input, onSent),
    onSuccess: (_r, vars) => {
      const toast = outcomeToast(vars.outcome.type);
      recordSuccess(toast.message, toast.color);
      setPending(null);
    },
  });
  const uploads = useFieldUploads(form);
  const provide = useMutation({
    mutationFn: (input: ProvideElicitationInput) => requestService.provide(input, onSent),
    onSuccess: () => recordSuccess("Answers sent to the agent", "green"),
  });
  // Whether the decline confirm (optional note) is open.
  const [declining, setDeclining] = useState(false);
  const decline = useMutation({
    mutationFn: (input: DeclineElicitationInput) => requestService.decline(input, onSent),
    onSuccess: () => {
      recordSuccess("Request declined", "orange");
      setDeclining(false);
    },
  });

  /// Emit a decision with the given outcome type + note (reasonCode unused in v1, no transition).
  const decideWith = (type: OutcomeType, outcomeNote: string | null) =>
    decide.mutate({ requestId, outcome: { type, note: outcomeNote, reasonCode: null }, transitionsTo: null });
  const approve = () => decideWith("APPROVE", noteOrNull());
  const reject = () => decideWith("REJECT", noteOrNull());
  const selectOutcome = (outcome: ExtraOutcome) => setPending(outcome);
  const startDecline = () => setDeclining(true);
  const confirmDecline = () => decline.mutate({ requestId, note: noteOrNull() });
  /// Leave the focused or decline confirm: clear the note error + any prior error, back to the quick path.
  const cancel = () => {
    setPending(null);
    setDeclining(false);
    note.setError(null);
    decide.reset();
    decline.reset();
  };
  /// Submit the focused outcome once its required note validates (Mantine paints "Required" otherwise).
  const confirm = async () => {
    if (!pending) {
      return;
    }
    if (await note.validate()) {
      return;
    }
    decideWith(pending, noteOrNull());
  };
  /// <form onSubmit>: Mantine validates (missing required fields paint "Required"), applies
  /// transformValues, hands us the finished answers.
  const submit = form.onSubmit((answers) => provide.mutate({ requestId, answers, transitionsTo: null }));

  const fieldForm: FieldForm = { form, suggestions, ...uploads };
  return {
    ...fieldForm,
    isElicitation: payload.type === "ElicitationRequested",
    submitted,
    fields,
    note,
    pending,
    pendingCopy: pending ? EXTRA_OUTCOME_COPY[pending] : null,
    declining,
    deciding: decide.isPending || provide.isPending || decline.isPending,
    error: decide.error ?? provide.error ?? decline.error,
    approve,
    reject,
    selectOutcome,
    startDecline,
    confirmDecline,
    cancel,
    confirm,
    submit,
  };
}
