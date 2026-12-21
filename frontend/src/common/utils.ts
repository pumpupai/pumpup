import { type ObjectId, objectId } from "@/rpc/runtime";

// Shared utility functions — add as needed
/** Format seconds to mm:ss */
export function formatTime(seconds: number): string {
  const mins = Math.floor(seconds / 60);
  const secs = Math.floor(seconds % 60);
  return `${mins}:${secs.toString().padStart(2, "0")}`;
}

/// Exhaustiveness guard: an unhandled `switch` branch fails to typecheck (the arg stops being
/// `never`) and throws loudly at runtime instead of silently falling through.
export function assertNever(value: never): never {
  throw new Error(`Unhandled variant: ${JSON.stringify(value)}`);
}

/// First character of a name/label, uppercased — the avatar fallback when there's no image.
/// "?" when empty or missing.
export function initialOf(value: string | null | undefined): string {
  return (value?.[0] ?? "?").toUpperCase();
}

/// Parse a URL/query id into a branded `ObjectId`, null when malformed — the runtime's `objectId()`
/// throws (and white-screens the SPA — no error boundary), so validate at the route boundary.
export function parseObjectId(s: string | null | undefined): ObjectId | null {
  return s != null && /^[0-9a-f]{24}$/i.test(s) ? (s as ObjectId) : null;
}

/// The all-zeros ObjectId — a well-formed stand-in input for a disabled query (its `enabled` gate
/// keeps it off the wire), instead of lying to the type system with `"" as ObjectId`.
export const NIL_OBJECT_ID = objectId("000000000000000000000000");

/// A 0–1 confidence ratio as a whole percent (`percent.format(0.87)` → "87%") — the one format for
/// agent confidence.
export const percent = new Intl.NumberFormat(undefined, { style: "percent", maximumFractionDigits: 0 });

/// A byte count as a human-readable size (`fileSize.format(1337000)` → "1.3MB").
export const fileSize = new Intl.NumberFormat(undefined, {
  notation: "compact",
  style: "unit",
  unit: "byte",
  unitDisplay: "narrow",
  maximumFractionDigits: 1,
});

// CONSTANTS
export const SESSION_ID = "sessionId";
// EVENTS
export const SHOW_UPDATE_MODAL = "SHOW_UPDATE_MODAL";
export const AUTH_SESSION_EXPIRED = "AUTH_SESSION_EXPIRED";
