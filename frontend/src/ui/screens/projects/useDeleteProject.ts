import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useLocation } from "wouter";
import { useUrlProjectId } from "@/hooks/useUrlProjectId";
import { routes } from "@/routes";
import type { ObjectId } from "@/rpc/runtime";
import type { ProjectService } from "@/services/ProjectService";
import { confirmDeleteProject } from "./confirmDeleteProject";

/// Asks, then deletes a project: off every list, and out of its pages to Home when the user is in it. Used by the project's
/// settings and the rail's right-click menu.
export function useDeleteProject(projectService: ProjectService) {
  const [, navigate] = useLocation();
  const urlProjectId = useUrlProjectId();
  const del = useMutation({
    mutationFn: (id: ObjectId) => projectService.delete(id),
    onSuccess: onDeleted,
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  function onDeleted(_r: unknown, id: ObjectId) {
    notifications.show({ message: "Project deleted" });
    if (id === urlProjectId) {
      navigate(routes.home);
    }
  }

  return {
    confirmDelete: (project: { id: ObjectId; name: string }) =>
      confirmDeleteProject(project.name, () => del.mutate(project.id)),
    deleting: del.isPending,
  };
}
