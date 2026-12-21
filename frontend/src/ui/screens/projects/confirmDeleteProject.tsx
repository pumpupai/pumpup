import { Text } from "@mantine/core";
import { modals } from "@mantine/modals";

/// Asks before deleting a project, naming what goes with it.
export function confirmDeleteProject(name: string, onConfirm: () => void) {
  modals.openConfirmModal({
    title: "Delete project",
    children: (
      <Text size="sm">Delete “{name}”? This permanently removes its agents, their runs and their event history.</Text>
    ),
    labels: { confirm: "Delete", cancel: "Cancel" },
    confirmProps: { color: "red" },
    onConfirm,
  });
}
