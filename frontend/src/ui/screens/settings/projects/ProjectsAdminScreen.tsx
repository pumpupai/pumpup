import { Button, Group, Paper, Skeleton, Stack, Table, Text } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ProjectIcon } from "@/ui/common/components/ProjectIcon";
import { TableFrame } from "@/ui/common/components/TableFrame";
import type { OrgProjectRow, ProjectsAdminVM } from "./ProjectsAdminViewModel";

export const ProjectsAdminScreen = injectComponent(InternalProjectsAdminScreen, ApplicationGraph);

/// The Projects pane — every project in the org with its owners; an admin makes themself an owner.
function InternalProjectsAdminScreen(p: DependenciesOf<ApplicationGraph, "useProjectsAdminViewModel">) {
  const vm = p.useProjectsAdminViewModel();
  return (
    <Stack gap="md">
      <Text c="dimmed" size="sm">
        Only a project's owners and members can open it. Make yourself an owner to take over a project.
      </Text>
      {vm.loading && <Skeleton h={72} />}
      {vm.empty && (
        <Paper p="lg" variant="surface">
          <Text c="dimmed" size="sm" ta="center">
            No projects yet.
          </Text>
        </Paper>
      )}
      {vm.rows.length > 0 && (
        <TableFrame>
          <Table verticalSpacing="sm">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Project</Table.Th>
                <Table.Th>Owners</Table.Th>
                <Table.Th />
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {vm.rows.map((row) => (
                <ProjectRowView key={row.id} row={row} vm={vm} />
              ))}
            </Table.Tbody>
          </Table>
        </TableFrame>
      )}
    </Stack>
  );
}

/// One project: its icon and name, its owners, and the takeover button.
function ProjectRowView(p: { row: OrgProjectRow; vm: ProjectsAdminVM }) {
  const { row, vm } = p;
  return (
    <Table.Tr>
      <Table.Td>
        <Group gap="xs" wrap="nowrap">
          <ProjectIcon icon={row.icon} />
          <Text fw={500} size="sm">
            {row.name}
          </Text>
        </Group>
      </Table.Td>
      <Table.Td>
        <Text size="sm">{row.owner}</Text>
      </Table.Td>
      <Table.Td>
        {row.canTakeOver && (
          <Group justify="flex-end" wrap="nowrap">
            <Button disabled={vm.busy} onClick={() => vm.confirmTakeOver(row)} size="xs" variant="default">
              Make me owner
            </Button>
          </Group>
        )}
      </Table.Td>
    </Table.Tr>
  );
}
