import type { ObjectId } from "@/rpc/runtime";
import type { RunData, RunRow, Status } from "@/rpc/types";
import { hasOutput, sortByAttention, startedRunsSummary, statusCounts } from "./sessionDisplay";

function run(status: Status, id = "1", createdAt: RunRow["createdAt"] = null): RunRow {
  return {
    id: id.repeat(24) as ObjectId,
    projectId: "a".repeat(24) as ObjectId,
    agentId: "b".repeat(24) as ObjectId,
    name: status,
    currentStepId: "s",
    status,
    waitingSince: null,
    createdAt,
  };
}

/// A stand-in instant — Node has no native Temporal; the sort reads only `epochMilliseconds`.
function instant(ms: number): RunRow["createdAt"] {
  return { epochMilliseconds: ms } as RunRow["createdAt"];
}

const empty: RunData = { text: "", data: {}, files: [] };

describe("hasOutput", () => {
  it("is false for an empty Output, and for whitespace-only text", () => {
    expect(hasOutput(empty)).toBe(false);
    expect(hasOutput({ ...empty, text: "  \n" })).toBe(false);
  });

  it("is true for any of text, data or files", () => {
    expect(hasOutput({ ...empty, text: "Found 3 listings" })).toBe(true);
    expect(hasOutput({ ...empty, data: { price: 120 } })).toBe(true);
    expect(hasOutput({ ...empty, files: [{ uploadId: "f".repeat(24) as ObjectId, label: "a.png" }] })).toBe(true);
  });
});

describe("statusCounts", () => {
  it("counts every status, zero included", () => {
    const runs = [run("RUNNING"), run("RUNNING"), run("WAITING"), run("ERROR")];
    expect(statusCounts(runs)).toEqual({ RUNNING: 2, WAITING: 1, ERROR: 1, DONE: 0, CANCELLED: 0 });
  });
});

describe("sortByAttention", () => {
  it("puts waiting, then failed, running, stopped, done first; newest first within a status", () => {
    const older = run("DONE", "2", instant(1));
    const newer = run("DONE", "3", instant(2));
    const runs = [older, run("CANCELLED"), newer, run("RUNNING"), run("ERROR"), run("WAITING")];
    expect(sortByAttention(runs).map((r) => r.status)).toEqual([
      "WAITING",
      "ERROR",
      "RUNNING",
      "CANCELLED",
      "DONE",
      "DONE",
    ]);
    expect(sortByAttention(runs).slice(-2)).toEqual([newer, older]);
  });
});

describe("startedRunsSummary", () => {
  it("counts each status present, in attention order", () => {
    const runs = [run("DONE"), run("DONE"), run("ERROR"), run("WAITING")];
    expect(startedRunsSummary(runs, null)).toBe("1 waiting · 1 failed · 2 done");
  });

  it("while the run waits, counts only the waited runs that finished", () => {
    const waited = [run("DONE", "2"), run("ERROR", "3"), run("RUNNING", "4")];
    const join = {
      startedEventId: "e".repeat(24) as ObjectId,
      agentId: "b".repeat(24) as ObjectId,
      strategy: "ALL" as const,
      runIds: waited.map((r) => r.id),
    };
    expect(startedRunsSummary([...waited, run("DONE", "5")], join)).toBe("2 of 3 finished");
  });
});
