import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { isProjectOwner } from "@/hooks/useIsProjectOwner";
import type { ObjectId } from "@/rpc/runtime";
import type { ProjectAdminRow, ProjectDetail } from "@/rpc/types";
import type { ProjectService } from "@/services/ProjectService";

/// One project as the list shows it; `canTakeOver` is false on the projects the caller owns.
export type OrgProjectRow = ProjectAdminRow & { owner: string; canTakeOver: boolean };

export type ProjectsAdminVM = ReturnType<typeof useProjectsAdminViewModel>;

/// The Settings › Projects view — every project in the org with its owners, and the admin's takeover.
export function useProjectsAdminViewModel(rpc: Rpc, projectService: ProjectService) {
  const list = rpc.projects.listAll.useQuery({});
  const takeOver = useMutation({
    mutationFn: (id: ObjectId) => projectService.takeOver(id),
    onSuccess: onTakenOver,
    onError: showError,
  });

  const rows: OrgProjectRow[] = R.pipe(
    list.data?.items ?? [],
    R.map((a) => ({ ...a, owner: a.ownerNames.join(", "), canTakeOver: !isProjectOwner(a) })),
    R.sortBy((r) => r.name.toLowerCase()),
  );

  function onTakenOver(project: ProjectDetail) {
    notifications.show({ message: `You are an owner of “${project.name}” now` });
  }

  function confirmTakeOver(row: OrgProjectRow) {
    modals.openConfirmModal({
      title: "Make me owner",
      children: `Become an owner of “${row.name}”? Its other owners stay owners.`,
      labels: { confirm: "Make me owner", cancel: "Cancel" },
      onConfirm: () => takeOver.mutate(row.id),
    });
  }

  return {
    loading: list.isPending,
    rows,
    empty: list.isSuccess && rows.length === 0,
    confirmTakeOver,
    busy: takeOver.isPending,
  };
}

function showError(e: { message: string }) {
  notifications.show({ color: "red", message: e.message });
}
