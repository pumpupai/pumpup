import cronstrue from "cronstrue";
import type { Schedule } from "@/rpc/types";
import { approxIn } from "@/ui/common/time";

/// Plain-English reading of a cron ("At 09:00 AM, Monday through Friday"); the raw cron when
/// cronstrue can't read it (the BE's Spring parser accepts forms this one doesn't).
export function summarize(cron: string): string {
  try {
    return cronstrue.toString(cron.trim());
  } catch {
    return cron;
  }
}

/// The schedule in words for a row or a badge, with " · Paused" when it is off.
export function scheduleLabel(s: Schedule): string {
  return s.enabled ? summarize(s.cron) : `${summarize(s.cron)} · Paused`;
}

/// When the schedule fires next, in words; "Paused" when it is off.
export function nextRunLine(s: Schedule): string {
  return s.enabled && s.nextFireAt ? `Next run around ${approxIn(s.nextFireAt.toString(), s.zone)}` : "Paused";
}
