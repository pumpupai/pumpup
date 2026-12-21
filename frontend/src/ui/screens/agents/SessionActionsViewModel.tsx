import { Text } from "@mantine/core";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { routes } from "@/routes";
import type { RunDetail } from "@/rpc/types";
import type { RunService } from "@/services/RunService";
import { isHalted, isLive } from "./sessionDisplay";

export type SessionActionsVM = ReturnType<typeof useSessionActionsViewModel>;

/// The run `...` menu's actions — whether stop (live runs) and resume (stopped / errored runs) apply
/// (the menu opens their reason modal), and delete (owner-only, confirmed; cascades the run's events).
/// Owns the delete mutation and the delete dialog; the menu just renders.
export function useSessionActionsViewModel(rpc: Rpc, runService: RunService, detail: RunDetail) {
  const isOwner = useIsProjectOwner(rpc, detail.projectId);
  const [, navigate] = useLocation();
  const del = useMutation({
    // The menu lives on the run's own page: leave it for the project's chat before the refetches, so the page never
    // paints the not-found.
    mutationFn: () => runService.delete(detail, () => navigate(routes.project(detail.projectId), { replace: true })),
    onSuccess: () => notifications.show({ message: `Run “${detail.name}” deleted` }),
    onError: (e) => notifications.show({ color: "red", message: `Couldn't delete the run: ${e.message}` }),
  });
  const canStop = isLive(detail.status);
  const canResume = isHalted(detail.status);
  return {
    isOwner,
    canStop,
    canResume,
    // A member on a done run has nothing to do here — no menu at all.
    hasActions: canStop || canResume || isOwner,
    confirmDelete: () =>
      modals.openConfirmModal({
        title: "Delete run",
        children: (
          <Text size="sm">Delete “{detail.name}”? This permanently removes the run and its event history.</Text>
        ),
        labels: { confirm: "Delete", cancel: "Cancel" },
        confirmProps: { color: "red" },
        onConfirm: () => del.mutate(),
      }),
  };
}
