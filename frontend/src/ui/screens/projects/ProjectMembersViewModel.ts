import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { backendConfig } from "@/infra/backend";
import { routes } from "@/routes";
import { type ObjectId, objectId } from "@/rpc/runtime";
import type { ProjectDetail, UserRow } from "@/rpc/types";
import type { ProjectService } from "@/services/ProjectService";

/// One member as the section shows it; `removable` on every row but the only owner's in an owner's view,
/// `lastOwner` on the only owner, whose toggle is off.
export type MemberRow = {
  id: ObjectId;
  name: string;
  email: string;
  owner: boolean;
  removable: boolean;
  lastOwner: boolean;
};

export type ProjectMembersVM = ReturnType<typeof useProjectMembersViewModel>;

/// The project's Members section: the people who see the project and, for an owner, add, remove and toggle owners.
export function useProjectMembersViewModel(rpc: Rpc, projectService: ProjectService, project: ProjectDetail) {
  const id = project.id;
  const isOwner = useIsProjectOwner(rpc, id);
  const [, navigate] = useLocation();
  const membersQuery = rpc.projects.listMembers.useQuery({ id });
  const candidatesQuery = rpc.projects.listCandidates.useQuery({ id }, { enabled: isOwner });
  // The person chosen in the add control, not yet added.
  const [picked, setPicked] = useState<string | null>(null);
  const updateMembers = useMutation({
    mutationFn: (members: ObjectId[]) => projectService.setMembers(id, members),
    onSuccess: onSaved,
    onError: showError,
  });
  const updateOwners = useMutation({
    mutationFn: (owners: ObjectId[]) => projectService.setOwners(id, owners),
    onSuccess: onSaved,
    onError: showError,
  });

  const rows: MemberRow[] = R.pipe(
    membersQuery.data?.items ?? [],
    R.map((u) => mkRow(u, project.owners, isOwner)),
    R.sortBy([(r) => r.owner, "desc"], (r) => r.name),
  );
  const addOptions = R.pipe(
    candidatesQuery.data?.items ?? [],
    R.filter((u) => !project.members.includes(u.id)),
    R.map((u) => ({ value: u.id, label: `${u.name} (${u.email})` })),
  );

  function onSaved() {
    setPicked(null);
  }

  function add() {
    if (picked) {
      updateMembers.mutate([...project.members, objectId(picked)]);
    }
  }

  function remove(row: MemberRow) {
    // an owner who removes themselves can no longer open the project
    const onLeft = () => row.id === backendConfig.systemInfo.userId && navigate(routes.home);
    updateMembers.mutate(
      project.members.filter((m) => m !== row.id),
      { onSuccess: onLeft },
    );
  }

  function toggleOwner(row: MemberRow) {
    const owners = row.owner ? project.owners.filter((o) => o !== row.id) : [...project.owners, row.id];
    updateOwners.mutate(owners);
  }

  return {
    isOwner,
    loading: membersQuery.isPending,
    rows,
    addOptions,
    picked,
    onPick: setPicked,
    add,
    remove,
    toggleOwner,
    busy: updateMembers.isPending || updateOwners.isPending,
  };
}

function mkRow(u: UserRow, owners: ObjectId[], isOwner: boolean): MemberRow {
  const owner = owners.includes(u.id);
  const lastOwner = owner && owners.length === 1;
  return { ...u, owner, removable: isOwner && !lastOwner, lastOwner };
}

function showError(e: { message: string }) {
  notifications.show({ color: "red", message: e.message });
}
