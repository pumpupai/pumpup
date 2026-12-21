import { keepPreviousData } from "@tanstack/react-query";
import * as R from "remeda";
import { NIL_OBJECT_ID } from "@/common/utils";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { objectId } from "@/rpc/runtime";
import type { TableSummary } from "@/rpc/types";
import { parsePage, useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { displayValue, type FormattedValue } from "@/ui/screens/context/metadataDisplay";

/// One grid row: its key value as the id, and each field's display value (null where the row has no such field).
export type TableRecord = { id: string; cells: Record<string, FormattedValue | null> };
export type TablesVM = ReturnType<typeof useTablesViewModel>;

const PAGE_SIZE = 50;

/// The project's Tables page: pick one table (`?table=`, else the first), then page its rows newest first (`?page=`).
/// Row writes send no live nudge, so the rows refetch on window focus and on page change.
export function useTablesViewModel(rpc: Rpc, projectId: string) {
  const id = objectId(projectId);
  const { get, set } = useQueryFilters();
  const projectQuery = rpc.projects.get.useQuery({ id });
  const tables = projectQuery.data?.tables ?? [];
  const table = tables.find((t) => t.id === get("table")) ?? tables.at(0) ?? null;
  const page = parsePage(get("page"));
  const rowsQuery = rpc.projects.tableRows.useQuery(
    { tableId: table?.id ?? NIL_OBJECT_ID, page: page - 1, pageSize: PAGE_SIZE },
    { enabled: table !== null, placeholderData: keepPreviousData, refetchOnWindowFocus: true },
  );

  return {
    project: projectQuery.data ?? null,
    loading: projectQuery.isPending,
    tableOptions: tables.map((t) => ({ value: t.id as string, label: t.name })),
    table,
    columns: table ? mkColumns(table) : [],
    records: table ? (rowsQuery.data?.rows ?? []).map((row) => toRecord(table, row)) : [],
    total: rowsQuery.data?.total ?? 0,
    page,
    pageSize: PAGE_SIZE,
    fetching: rowsQuery.isFetching,
    error: rowsQuery.error?.message ?? null,
    setPage: (p: number) => set({ page: p === 1 ? null : String(p) }),
    setTable: (v: string | null) => set({ table: v, page: null }),
  };
}

/// The key field first, then the other fields seen in the rows, first seen first.
function mkColumns(table: TableSummary): string[] {
  return [table.keyField, ...table.fields.filter((f) => f !== table.keyField)];
}

function toRecord(table: TableSummary, row: Record<string, unknown>): TableRecord {
  const cells = R.fromKeys(mkColumns(table), (f) => (f in row ? displayValue(row[f]) : null));
  return { id: String(row[table.keyField]), cells };
}
