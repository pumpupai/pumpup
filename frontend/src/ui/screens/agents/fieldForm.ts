import type { UseFormReturnType } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import * as R from "remeda";
import { uploadFile } from "@/hooks/uploads";
import type { Attachment, Field, FileField } from "@/rpc/types";

/// Choice fields with this many options or fewer render inline (option cards), more get a dropdown.
export const INLINE_OPTIONS_MAX = 5;

/// The agent's suggestion for one field, as its callout shows it. `value` is null when it pre-filled the
/// control (the box already shows it); `attached`: the callout joins the bottom of the field's input box.
export type Suggestion = { lead: string; value: string | null; detail: string; attached: boolean };

/// A form of `Field`s keyed by field id, as `FieldInput` renders it: a request's answer or a filled-in project form.
export type FieldValues = UseFormReturnType<Record<string, unknown>>;

/// What `FieldInput` needs from the view model that owns its form.
export type FieldForm = {
  form: FieldValues;
  suggestions: Record<string, Suggestion | undefined>;
  pickFiles: (field: FileField, picked: File | File[] | null) => void;
  removeFile: (fieldId: string, index: number) => void;
  uploading: boolean;
};

/// The value an untouched control displays — every field is seeded so inputs stay controlled;
/// what the controls show is what's submitted (empty controls are simply omitted).
export function emptyValue(field: Field): unknown {
  switch (field.type) {
    case "Switch":
      return false;
    case "Slider":
      return field.min;
    case "Multiselect":
    case "FileField":
      return [];
    default:
      return "";
  }
}

/// Mantine submit validator for one field. Required-ness on empty controls (Switch/Slider exempt —
/// they always display a valid value), plus Number checks: NumberInput holds a string while the
/// entry isn't a valid number, and its min/max/integerOnly props are hints, not submit validation.
export function validator(field: Field) {
  return (value: unknown): string | null => {
    if (R.isEmptyish(value)) {
      const exempt = field.type === "Switch" || field.type === "Slider";
      return field.required && !exempt ? "Required" : null;
    }
    if (field.type !== "Number") {
      return null;
    }
    if (typeof value !== "number") {
      return "Enter a valid number";
    }
    if (field.integerOnly && !Number.isInteger(value)) {
      return "Enter a whole number";
    }
    if (field.min != null && value < field.min) {
      return `Must be at least ${field.min}`;
    }
    if (field.max != null && value > field.max) {
      return `Must be at most ${field.max}`;
    }
    return null;
  };
}

/// Drops empty controls ("" / [] / cleared) from submitted values; `0`/`false` are real answers.
export function dropEmpty(values: Record<string, unknown>): Record<string, unknown> {
  return R.pickBy(values, (v) => !R.isEmptyish(v));
}

/// The file controls of a field form: picked files upload, then land as `{uploadId, label}` on their field.
export function useFieldUploads(form: FieldValues) {
  /// Upload every picked file, then land its `{uploadId, label}` on the field — appended for a multiple
  /// field, replacing for a single. A failed sibling orphans; the sweep deletes it.
  const upload = useMutation({
    mutationFn: (vars: { field: FileField; files: File[] }): Promise<Attachment[]> =>
      Promise.all(vars.files.map(async (f) => ({ uploadId: await uploadFile(f), label: f.name }))),
    onSuccess: (entries, { field }) => {
      if (field.multiple) {
        // The field is seeded with [] (emptyValue), so prev is always an Attachment[].
        form.setFieldValue(field.id, (prev) => [...(prev as Attachment[]), ...entries]);
      } else {
        form.setFieldValue(field.id, entries);
      }
    },
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  /// FileButton's pick — one File (single), a File[] (multiple), or null when the dialog is cancelled.
  const pickFiles = (field: FileField, picked: File | File[] | null) => {
    const files = picked === null ? [] : [picked].flat();
    if (files.length > 0) {
      upload.mutate({ field, files });
    }
  };
  /// Drop a chosen file from the answer — the unclaimed upload orphans and the sweep deletes it.
  const removeFile = (fieldId: string, index: number) => form.removeListItem(fieldId, index);
  return { pickFiles, removeFile, uploading: upload.isPending };
}
