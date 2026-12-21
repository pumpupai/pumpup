import { useLocation, useSearch } from "wouter";

declare const Temporal: typeof globalThis.Temporal;

/// Read/write URL query params for list filters. Multi-value filters are comma-joined.
/// Setting filters replaces history (no per-keystroke history spam) and is shareable/back-able.
export function useQueryFilters() {
  const search = useSearch();
  const [location, navigate] = useLocation();
  const params = new URLSearchParams(search);

  function set(updates: Record<string, string | null>) {
    const next = new URLSearchParams(search);
    for (const [key, value] of Object.entries(updates)) {
      if (value === null || value === "") {
        next.delete(key);
      } else {
        next.set(key, value);
      }
    }
    const qs = next.toString();
    navigate(qs ? `${location}?${qs}` : location, { replace: true });
  }

  return { get: (key: string) => params.get(key) ?? "", set };
}

/// 1-based page from `?page=`; anything but a positive integer is 1.
export function parsePage(s: string): number {
  const n = Number(s);
  return Number.isInteger(n) && n >= 1 ? n : 1;
}

/// `YYYY-MM-DD` (picker/URL string) → local start-of-day Instant; `plusDays=1` gives the half-open
/// upper bound that makes the picker's end date inclusive. Null when absent or on URL junk.
export function dayStartInstant(day: string, plusDays: number): Temporal.Instant | null {
  if (!day) {
    return null;
  }
  try {
    const date = Temporal.PlainDate.from(day).add({ days: plusDays });
    return date.toZonedDateTime(Temporal.Now.timeZoneId()).toInstant();
  } catch {
    return null;
  }
}
