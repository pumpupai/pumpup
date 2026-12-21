import { Code } from "@mantine/core";
import { DataTable, type DataTableColumn, type DataTableSortStatus } from "mantine-datatable";
import { useMemo, useState } from "react";
import * as R from "remeda";
import { MetadataValue } from "@/ui/screens/context/MetadataValue";
import { displayValue, type FormattedValue } from "@/ui/screens/context/metadataDisplay";
import type { DataTable as DataTableBlock } from "./reportTypes";
import { type DatasetRows, type FileLookup, WithDataset } from "./WithDataset";

type RowRecord = { id: number; cells: DatasetRows["rows"][number] };

const PAGE_SIZE = 25;
/// No header shows a sort arrow until one is clicked.
const UNSORTED: DataTableSortStatus<RowRecord> = { columnAccessor: "", direction: "asc" };
const DATE = new Intl.DateTimeFormat(undefined, { dateStyle: "medium" });
const DATE_TIME = new Intl.DateTimeFormat(undefined, { dateStyle: "medium", timeStyle: "short" });

/// One of the report's datasets as a sortable, paged table.
export function DatasetTable(p: { block: DataTableBlock; file: FileLookup }) {
  return (
    <WithDataset file={p.file} name={p.block.dataset}>
      {(d) => <RowsTable columns={d.columns} rows={d.rows} />}
    </WithDataset>
  );
}

/// The rows in the agent's order until a column header is clicked.
function RowsTable(p: DatasetRows) {
  const records = useMemo(() => p.rows.map((cells, id) => ({ id, cells })), [p.rows]);
  const columns = useMemo(() => p.columns.map(toColumn), [p.columns]);
  const [sortStatus, setSortStatus] = useState<DataTableSortStatus<RowRecord>>();
  const [page, setPage] = useState(1);
  const sorted = useMemo(() => sortRecords(records, sortStatus), [records, sortStatus]);
  const shown = sorted.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  function changeSort(s: DataTableSortStatus<RowRecord>) {
    setSortStatus(s);
    setPage(1);
  }
  return (
    <DataTable<RowRecord>
      borderRadius="md"
      columns={columns}
      defaultColumnProps={{ noWrap: true, sortable: true }}
      highlightOnHover
      idAccessor="id"
      minHeight={180}
      noRecordsText="No rows."
      onPageChange={setPage}
      onSortStatusChange={changeSort}
      page={page}
      records={shown}
      recordsPerPage={PAGE_SIZE}
      scrollAreaProps={{ type: "auto" }}
      sortStatus={sortStatus ?? UNSORTED}
      totalRecords={records.length}
      withTableBorder
    />
  );
}

/// One dataset column; the accessor is the column name, read from `cells`.
function toColumn(name: string): DataTableColumn<RowRecord> {
  return { accessor: name, title: name, render: (r) => <ReportCell value={r.cells[name]} /> };
}

/// A nested value shows as JSON code, anything else as its text or link; null is empty.
function ReportCell(p: { value: unknown }) {
  const v = cellValue(p.value);
  return v && (v.json ? <Code>{v.text}</Code> : <MetadataValue value={v} />);
}

/// A dataset cell for display: null for an empty cell, a date as text, anything else as `displayValue` shapes it.
function cellValue(v: unknown): FormattedValue | null {
  if (v == null) {
    return null;
  }
  if (v instanceof Date) {
    return displayValue(isMidnight(v) ? DATE.format(v) : DATE_TIME.format(v));
  }
  return displayValue(v);
}

/// A date column's values sit at local midnight (see `toPlain` in `hooks/reports.ts`).
function isMidnight(d: Date): boolean {
  return d.getTime() === new Date(d).setHours(0, 0, 0, 0);
}

function sortRecords(records: RowRecord[], s: DataTableSortStatus<RowRecord> | undefined): RowRecord[] {
  if (!s) {
    return records;
  }
  const column = String(s.columnAccessor);
  return R.sortBy(records, [(r) => r.cells[column] == null, "asc"], [(r) => sortKey(r.cells[column]), s.direction]);
}

/// Numbers and dates sort numerically, anything else by its text; empty cells sort last (see `sortRecords`).
function sortKey(v: unknown): number | string {
  return typeof v === "number" || v instanceof Date ? Number(v) : String(v ?? "");
}
