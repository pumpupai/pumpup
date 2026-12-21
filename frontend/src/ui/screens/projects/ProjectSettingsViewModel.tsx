import { isNotEmpty, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useEffect } from "react";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { objectId } from "@/rpc/runtime";
import type { ProjectDetail } from "@/rpc/types";
import type { ProjectService } from "@/services/ProjectService";
import { useDeleteProject } from "./useDeleteProject";

type FormValues = { name: string };

export type ProjectSettingsVM = ReturnType<typeof useProjectSettingsViewModel>;

/// The project's Settings page: the rename form (Save is live once the field is dirty) and the delete with its confirm
/// dialog. Both are for the owner only.
export function useProjectSettingsViewModel(rpc: Rpc, projectService: ProjectService, projectId: string) {
  const id = objectId(projectId);
  const isOwner = useIsProjectOwner(rpc, id);
  const projectQuery = rpc.projects.get.useQuery({ id });
  const project = projectQuery.data ?? null;
  const form = useForm<FormValues>({
    mode: "uncontrolled",
    initialValues: { name: "" },
    validate: { name: isNotEmpty("Name is required") },
  });
  // biome-ignore lint/correctness/useExhaustiveDependencies: rebase only when the stored name changes
  useEffect(rebaseUntouched, [project?.name]);
  const update = useMutation({
    mutationFn: (name: string) => projectService.rename(id, name),
    onSuccess: onRenamed,
    onError: showError,
  });
  const deleteProject = useDeleteProject(projectService);

  /// The loaded name, or a rename from elsewhere (the Assistant, another tab), fills a field the user has not edited.
  function rebaseUntouched() {
    if (project && !form.isDirty()) {
      rebase(project.name);
    }
  }

  function onRenamed(updated: ProjectDetail) {
    notifications.show({ message: "Project renamed" });
    rebase(updated.name);
  }

  /// Make `name` the form's clean baseline.
  function rebase(name: string) {
    form.setInitialValues({ name });
    form.reset();
  }

  function confirmDelete() {
    if (project) {
      deleteProject.confirmDelete(project);
    }
  }

  return {
    project,
    loading: projectQuery.isPending,
    form,
    onSubmit: form.onSubmit((v) => {
      if (isOwner) {
        update.mutate(v.name.trim());
      }
    }),
    dirty: form.isDirty(),
    saving: update.isPending,
    isOwner,
    deleting: deleteProject.deleting,
    confirmDelete,
  };
}

function showError(e: { message: string }) {
  notifications.show({ color: "red", message: e.message });
}
