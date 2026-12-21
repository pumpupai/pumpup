import { Badge, Box, Button, Group, Select, Skeleton, Stack, Switch, Table, Text } from "@mantine/core";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { ProjectDetail } from "@/rpc/types";
import { TableFrame } from "@/ui/common/components/TableFrame";
import type { MemberRow, ProjectMembersVM } from "./ProjectMembersViewModel";

type Props = DependenciesOf<ApplicationGraph, "useProjectMembersViewModel"> & { project: ProjectDetail };

export const ProjectMembers = injectComponent(InternalProjectMembers, ApplicationGraph);

/// The project's members, in Settings' Team section — who sees the project; an owner adds, removes and toggles owners.
function InternalProjectMembers(p: Props) {
  const vm = p.useProjectMembersViewModel(p.project);
  if (vm.loading) {
    return <Skeleton h={72} />;
  }
  return (
    <Stack gap="sm">
      {vm.isOwner && (
        <Group gap="xs" wrap="nowrap">
          <Select
            aria-label="Add a member"
            comboboxProps={{ shadow: "md" }}
            data={vm.addOptions}
            flex={1}
            nothingFoundMessage="No one to add"
            onChange={vm.onPick}
            placeholder="Add a person from your organization"
            searchable
            value={vm.picked}
          />
          <Button disabled={!vm.picked} loading={vm.busy} onClick={vm.add} size="sm" variant="default">
            Add
          </Button>
        </Group>
      )}
      <TableFrame>
        <Table verticalSpacing="sm">
          <Table.Tbody>
            {vm.rows.map((row) => (
              <MemberRowView key={row.id} row={row} vm={vm} />
            ))}
          </Table.Tbody>
        </Table>
      </TableFrame>
    </Stack>
  );
}

/// One member: name over email, the owner badge, and for an owner the owner toggle and remove.
function MemberRowView(p: { row: MemberRow; vm: ProjectMembersVM }) {
  const { row, vm } = p;
  return (
    <Table.Tr>
      <Table.Td>
        <Group gap="xs">
          <Box>
            <Text fw={500} size="sm">
              {row.name}
            </Text>
            <Text c="dimmed" size="xs">
              {row.email}
            </Text>
          </Box>
          {row.owner && (
            <Badge size="xs" variant="light">
              Owner
            </Badge>
          )}
        </Group>
      </Table.Td>
      <Table.Td>
        {vm.isOwner && (
          <Group gap="xs" justify="flex-end" wrap="nowrap">
            <Switch
              checked={row.owner}
              disabled={vm.busy || row.lastOwner}
              label="Owner"
              onChange={() => vm.toggleOwner(row)}
              size="xs"
            />
            {row.removable && (
              <Button color="red" disabled={vm.busy} onClick={() => vm.remove(row)} size="xs" variant="subtle">
                Remove
              </Button>
            )}
          </Group>
        )}
      </Table.Td>
    </Table.Tr>
  );
}
