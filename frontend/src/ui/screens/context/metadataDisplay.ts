import * as R from "remeda";

/// One metadata value shaped for display — the one rule for every bag surface (a run's rail, the
/// agent Data card, an event's key/value table). `text` always: arrays comma-join, nested values
/// are compact JSON (`json` marks those so a surface can set them in code), everything else reads as
/// is; `href` when the value is an http(s) URL worth linking.
export type FormattedValue = { text: string; href: string | null; json: boolean };

/// One key/value row of a bag.
export type MetadataRow = { key: string; value: FormattedValue };

/// One field of a run's bag — its value, plus `rows` when it is an object unfolded one level
/// (deeper nesting stays JSON inside those rows).
export type MetadataItem = MetadataRow & { rows: MetadataRow[] | null };

export function displayValue(value: unknown): FormattedValue {
  if (typeof value === "string" && isHttpUrl(value)) {
    return { text: value, href: value, json: false };
  }
  if (Array.isArray(value)) {
    return { text: value.join(", "), href: null, json: false };
  }
  if (typeof value === "object" && value !== null) {
    return { text: JSON.stringify(value), href: null, json: true };
  }
  return { text: String(value), href: null, json: false };
}

export function metadataRows(bag: Record<string, unknown>): MetadataRow[] {
  return Object.entries(bag).map(([key, value]) => ({ key, value: displayValue(value) }));
}

export function metadataFields(bag: Record<string, unknown>): MetadataItem[] {
  return Object.entries(bag).map(([key, value]) => ({
    key,
    value: displayValue(value),
    rows: R.isPlainObject(value) ? metadataRows(value) : null,
  }));
}

/// Whether a string is an http(s) URL worth linking — uses the URL parser, not a regex.
function isHttpUrl(v: string): boolean {
  if (!URL.canParse(v)) {
    return false;
  }
  const { protocol } = new URL(v);
  return protocol === "http:" || protocol === "https:";
}
