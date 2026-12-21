import { Alert, Box, Card, Code, Select, Stack, Text } from "@mantine/core";
import { DataTable, type DataTableColumn } from "mantine-datatable";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { NotLoaded } from "@/ui/common/components/NotLoaded";
import { PAGE_WIDTH, Page } from "@/ui/common/components/Page";
import { MetadataValue } from "@/ui/screens/context/MetadataValue";
import type { FormattedValue } from "@/ui/screens/context/metadataDisplay";
import type { TableRecord } from "./TablesViewModel";

type Props = DependenciesOf<ApplicationGraph, "useTablesViewModel"> & { projectId: string };

export const TablesScreen = injectComponent(InternalTablesScreen, ApplicationGraph);

/// The project's tables, view only: a picker, the table's description, and its rows as a paged grid.
function InternalTablesScreen(p: Props) {
  const vm = p.useTablesViewModel(p.projectId);
  if (!vm.project) {
    return <NotLoaded loading={vm.loading} noun="Project" />;
  }
  if (!vm.table) {
    return (
      <Page size={PAGE_WIDTH} subtitle={<TablesSubtitle />} title="Tables">
        <Card padding="lg" radius="sm" variant="surface">
          <Text c="dimmed" size="sm">
            No tables yet. Ask the project's Assistant to add one.
          </Text>
        </Card>
      </Page>
    );
  }
  const columns = vm.columns.map(toColumn);
  return (
    <Page
      fill
      size={PAGE_WIDTH}
      // The picker is part of the header, under the page's description; the chosen table's own description heads its rows.
      subtitle={
        <Stack gap="sm">
          <TablesSubtitle />
          <Select allowDeselect={false} data={vm.tableOptions} onChange={vm.setTable} value={vm.table.id} w={260} />
        </Stack>
      }
      title="Tables"
    >
      {vm.error && (
        <Alert color="red" title="Failed to load rows">
          {vm.error}
        </Alert>
      )}
      {/* The chosen table's description just above its rows, then the rows; definite-height flex children, so the
          DataTable's own ScrollArea scrolls, not the page. */}
      <Stack flex={1} gap="xs" mih={0}>
        {vm.table.description && <Text c="dimmed">{vm.table.description}</Text>}
        <Box flex={1} mih={0}>
          <DataTable<TableRecord>
            borderRadius="md"
            columns={columns}
            defaultColumnProps={{ noWrap: true }}
            fetching={vm.fetching}
            height="100%"
            highlightOnHover
            idAccessor="id"
            minHeight={180}
            noRecordsText="No rows yet."
            onPageChange={vm.setPage}
            page={vm.page}
            pinFirstColumn
            records={vm.records}
            recordsPerPage={vm.pageSize}
            scrollAreaProps={{ type: "auto" }}
            totalRecords={vm.total}
            //withColumnBorders
            withTableBorder
          />
        </Box>
      </Stack>
    </Page>
  );
}

/// One field's column; a row without the field shows an empty cell.
function toColumn(field: string): DataTableColumn<TableRecord> {
  return { accessor: field, title: field, render: (r) => r.cells[field] && <Cell value={r.cells[field]} /> };
}

/// A nested value shows as JSON code, anything else as its text or link.
function Cell(p: { value: FormattedValue }) {
  return p.value.json ? <Code>{p.value.text}</Code> : <MetadataValue value={p.value} />;
}

/// What tables are, under the page title.
function TablesSubtitle() {
  return (
    <Text c="dimmed" lh="md">
      Your agents use Tables to save data and share it with you.
    </Text>
  );
}
