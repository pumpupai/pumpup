import { type QueryClient, type UseQueryResult, useQuery, useQueryClient } from "@tanstack/react-query";
import { parquetMetadata, parquetReadObjects, parquetSchema, type SchemaElement } from "hyparquet";
import { compressors } from "hyparquet-compressors";
import * as R from "remeda";
import { parseObjectId } from "@/common/utils";
import { type ResolvedUpload, UPLOAD_STALE_TIME, uploadQuery } from "@/hooks/uploads";
import type { ObjectId } from "@/rpc/runtime";
import { isMarkdown } from "@/ui/common/components/report/reportDisplay";
import type { Report } from "@/ui/common/components/report/reportTypes";

/// A report with its files resolved; `file` looks up a dataset or image by its name in `report.files`.
export type LoadedReport = { report: Report; file: (name: string) => ResolvedUpload | undefined };

/// A dataset's rows, or its row count when it is over `ROW_CAP`.
export type Dataset = { columns: string[]; rows: Record<string, unknown>[] } | { tooLarge: number };

/// The most rows one dataset loads into the browser.
export const ROW_CAP = 50_000;

/// Load a saved report and resolve its files. Refreshes with the signed URLs, so `staleTime` matches theirs.
export function useReport(uploadId: ObjectId): UseQueryResult<LoadedReport> {
  const queryClient = useQueryClient();
  return useQuery({
    queryKey: ["report", uploadId],
    queryFn: () => loadReport(queryClient, uploadId),
    staleTime: UPLOAD_STALE_TIME,
  });
}

async function loadReport(queryClient: QueryClient, uploadId: ObjectId): Promise<LoadedReport> {
  const upload = await queryClient.fetchQuery(uploadQuery(uploadId));
  const resp = await fetchOk(upload.url);
  // Markdown renders through the same blocks: wrapped in memory as a one-block report, with no files
  if (isMarkdown(upload)) {
    const text = await resp.text();
    return { report: { version: 1, blocks: [{ type: "markdown", id: "md", text }] }, file: () => undefined };
  }
  const report = (await resp.json()) as Report;
  const resolved = await Promise.all(
    R.entries(report.files ?? {}).map(([name, raw]) => resolveFile(queryClient, raw).then((u) => [name, u] as const)),
  );
  const byName = R.fromEntries(resolved);
  return { report, file: (name) => byName[name] };
}

/// A malformed id resolves to nothing, so its block shows an unknown file.
function resolveFile(queryClient: QueryClient, raw: string): Promise<ResolvedUpload | undefined> {
  const id = parseObjectId(raw);
  return id ? queryClient.fetchQuery(uploadQuery(id)) : Promise.resolve(undefined);
}

/// Load a dataset's Parquet rows. A saved dataset never changes, so it is fetched once per upload.
export function useDataset(upload: ResolvedUpload | undefined): UseQueryResult<Dataset> {
  return useQuery({
    queryKey: ["dataset", upload?.id],
    queryFn: () => loadDataset(upload?.url ?? ""),
    enabled: upload !== undefined,
    staleTime: Number.POSITIVE_INFINITY,
  });
}

async function loadDataset(url: string): Promise<Dataset> {
  const file = await fetchOk(url).then((r) => r.arrayBuffer());
  const metadata = parquetMetadata(file);
  const count = Number(metadata.num_rows);
  if (count > ROW_CAP) {
    return { tooLarge: count };
  }
  const fields = parquetSchema(metadata).children.map((c) => c.element);
  const zoned = new Set(fields.filter(isZoned).map((f) => f.name));
  const rows = await parquetReadObjects({ file, metadata, compressors });
  return {
    columns: fields.map((f) => f.name),
    rows: rows.map((row) => R.mapValues(row, (v, column) => toPlain(v, zoned.has(column)))),
  };
}

/// A timestamp saved with a time zone decodes to its true instant, so it needs no wall-clock shift.
function isZoned(f: SchemaElement): boolean {
  return f.logical_type?.type === "TIMESTAMP" && f.logical_type.isAdjustedToUTC;
}

/// INT64 columns decode to bigint, which Vega and `Intl` cannot take.
function toPlain(v: unknown, zoned: boolean): unknown {
  if (typeof v === "bigint") {
    return Number(v);
  }
  return v instanceof Date && !zoned ? toLocalWallClock(v) : v;
}

/// Parquet dates and naive timestamps decode as UTC; Vega and the table show local time, so keep the written wall clock.
function toLocalWallClock(d: Date): Date {
  return new Date(
    d.getUTCFullYear(),
    d.getUTCMonth(),
    d.getUTCDate(),
    d.getUTCHours(),
    d.getUTCMinutes(),
    d.getUTCSeconds(),
    d.getUTCMilliseconds(),
  );
}

async function fetchOk(url: string): Promise<Response> {
  const resp = await fetch(url);
  if (!resp.ok) {
    throw new Error(`Failed to fetch a report file: ${resp.status}`);
  }
  return resp;
}
