/// <reference types="node" />
import { readFileSync } from "node:fs";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { renderHook, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { objectId } from "@/rpc/runtime";
import { useDataset } from "./reports";

function mkUpload(fixture: string) {
  return {
    id: objectId("0123456789abcdef01234567"),
    url: fixture,
    contentType: "application/vnd.apache.parquet",
    size: 0,
  };
}

function renderDataset(fixture: string) {
  const bytes = readFileSync(`src/hooks/__fixtures__/${fixture}`);
  vi.stubGlobal("fetch", () => Promise.resolve(new Response(bytes)));
  const client = new QueryClient();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={client}>{children}</QueryClientProvider>
  );
  return renderHook(() => useDataset(mkUpload(fixture)), { wrapper });
}

/// Fixtures written by `pumpup.report` (zstd Parquet). A zone behind UTC shows a date read as UTC midnight a day early.
describe("useDataset", () => {
  beforeEach(() => vi.stubEnv("TZ", "America/Los_Angeles"));
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.unstubAllGlobals();
  });

  it("decodes int64 to numbers, keeps the written wall clock of dates and plain timestamps, and the instant of zoned ones", async () => {
    const { result } = renderDataset("small.parquet");
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data).toEqual({
      columns: ["count", "day", "at", "name", "at_utc"],
      rows: [
        {
          count: 1,
          day: new Date(2026, 0, 1),
          at: new Date(2026, 0, 1, 9, 30),
          name: "a",
          at_utc: new Date(Date.UTC(2026, 0, 1, 17)),
        },
        {
          count: Number.MAX_SAFE_INTEGER,
          day: new Date(2026, 5, 30),
          at: new Date(2026, 5, 30, 23, 59),
          name: "b",
          at_utc: new Date(Date.UTC(2026, 5, 30, 17)),
        },
        { count: null, day: null, at: null, name: null, at_utc: null },
      ],
    });
  });

  it("gives the row count of a dataset over the row cap", async () => {
    const { result } = renderDataset("big.parquet");
    await waitFor(() => expect(result.current.isSuccess).toBe(true));
    expect(result.current.data).toEqual({ tooLarge: 50_001 });
  });
});
