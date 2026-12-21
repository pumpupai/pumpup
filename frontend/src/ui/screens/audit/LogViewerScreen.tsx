import { Alert, Box, Group, Select, Text, TextInput } from "@mantine/core";
import { DatePickerInput } from "@mantine/dates";
import { DataTable, type DataTableColumn } from "mantine-datatable";
import type { DependenciesOf } from "react-obsidian";
import { injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { Page } from "@/ui/common/components/Page";
import type { LogRow } from "./LogViewerViewModel";

const renderRun = (r: LogRow) => (
  <Text ff="monospace" size="xs">
    {r.runId}
  </Text>
);

/// No sortable flags — the server's sort is fixed `_id` desc (newest first). Only fields every
/// event shares are columns; auto-sized (`defaultColumnProps` noWrap), h-scroll + pinned Run
/// when narrow.
const columns: DataTableColumn<LogRow>[] = [
  { accessor: "eventType", title: "Type" },
  { accessor: "time", title: "Time" },
  { accessor: "agentName", title: "Agent" },
  { accessor: "source", title: "Source" },
  { accessor: "owner", title: "Owner" },
  { accessor: "transitionTo", title: "Transition to" },
  { accessor: "runId", title: "Run", render: renderRun },
];

export const LogViewerScreen = injectComponent(InternalLogViewerScreen, ApplicationGraph);

/// Tenancy-wide audit log on `events.list` — URL-param filters, row click opens the owning run.
function InternalLogViewerScreen(p: DependenciesOf<ApplicationGraph, "useLogViewerViewModel">) {
  const vm = p.useLogViewerViewModel();

  return (
    <Page
      actions={
        <Text c="dimmed" size="sm">
          {vm.total} events
        </Text>
      }
      fill
      title="Logs"
    >
      <Group align="flex-end" gap="sm">
        <Select
          clearable
          data={vm.projectOptions}
          onChange={vm.setProject}
          placeholder="Project"
          searchable
          size="xs"
          value={vm.filters.projectId}
          w={200}
        />
        <Select
          clearable
          data={vm.agentOptions}
          onChange={vm.setAgent}
          placeholder="Agent"
          searchable
          size="xs"
          value={vm.filters.agentId}
          w={200}
        />
        <DatePickerInput
          clearable
          onChange={vm.setDateRange}
          placeholder="Date range"
          size="xs"
          type="range"
          value={vm.filters.dateRange}
          w={230}
          withNativeLevelSelect
        />
        <TextInput
          onChange={(e) => vm.setRunId(e.currentTarget.value)}
          placeholder="Run id"
          size="xs"
          value={vm.filters.runId}
          w={210}
        />
      </Group>

      {vm.error && (
        <Alert color="red" title="Failed to load events">
          {vm.error}
        </Alert>
      )}

      {/* Definite-height flex child → the DataTable's embedded ScrollArea scrolls, not the page. */}
      <Box flex={1} mih={0}>
        <DataTable<LogRow>
          borderRadius="md"
          columns={columns}
          defaultColumnProps={{ noWrap: true }}
          fetching={vm.fetching}
          height="100%"
          highlightOnHover
          idAccessor="id"
          minHeight={180}
          noRecordsText="No events match these filters."
          onPageChange={vm.setPage}
          onRowClick={vm.onRowClick}
          page={vm.page}
          pinLastColumn
          records={vm.rows}
          recordsPerPage={vm.pageSize}
          scrollAreaProps={{ type: "auto" }}
          totalRecords={vm.total}
          withTableBorder
        />
      </Box>
    </Page>
  );
}
