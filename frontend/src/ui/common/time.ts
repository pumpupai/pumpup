import dayjs from "dayjs";
import relativeTime from "dayjs/plugin/relativeTime";
import timezone from "dayjs/plugin/timezone";
import utc from "dayjs/plugin/utc";

dayjs.extend(relativeTime);
dayjs.extend(utc);
dayjs.extend(timezone);

/// "3 hours ago" — for dense, scannable timestamps. Takes ISO strings or Temporal values; "" when absent.
export const relative = (t: string | { toString(): string } | null | undefined) =>
  t ? dayjs(t.toString()).fromNow() : "";

/// "May 21, 14:32" — absolute fallback where exact time matters.
export const absolute = (iso: string) => dayjs(iso).format("MMM D, HH:mm");

/// "May 21, 14:32" in a named IANA zone — for times that belong to a schedule's zone, not the viewer's.
export const absoluteIn = (iso: string, zone: string) => dayjs(iso).tz(zone).format("MMM D, HH:mm");

/// "May 21, 9am" in a named IANA zone — a scheduled time, which fires within the scheduler's tick, not
/// on the minute; minutes only when the cron sets them ("May 21, 9:30am"). ISO string or Date.
export const approxIn = (at: string | Date, zone: string) => {
  const t = dayjs(at).tz(zone);
  return t.format(t.minute() === 0 ? "MMM D, ha" : "MMM D, h:mma");
};

/// "Dec 2, 2020" — date only, for "created on" style metadata.
export const day = (iso: string) => dayjs(iso).format("MMM D, YYYY");

/// "2026-05-21T14:32" — local time to the minute, for generated names.
export const minute = (iso: string) => dayjs(iso).format("YYYY-MM-DDTHH:mm");

/// "2026-05-21 14:32:07" — full sortable timestamp for log/audit rows.
export const timestamp = (iso: string) => dayjs(iso).format("YYYY-MM-DD HH:mm:ss");
