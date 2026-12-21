import { Text } from "@mantine/core";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { routes } from "@/routes";
import type { AgentDetail } from "@/rpc/types";
import type { AgentService } from "@/services/AgentService";

export type AgentActionsVM = ReturnType<typeof useAgentActionsViewModel>;

/// The agent Settings tab's Danger zone — delete (owner-only, confirmed). Owns the mutation, toast
/// and confirm dialog; the section just renders.
export function useAgentActionsViewModel(rpc: Rpc, agentService: AgentService, agent: AgentDetail) {
  const isOwner = useIsProjectOwner(rpc, agent.projectId);
  const [, navigate] = useLocation();
  const del = useMutation({
    mutationFn: () => agentService.delete(agent),
    onSuccess: () => {
      notifications.show({ message: `Agent “${agent.name}” deleted` });
      navigate(routes.project(agent.projectId));
    },
  });
  return {
    isOwner,
    confirmDelete: () =>
      modals.openConfirmModal({
        title: "Delete agent",
        children: <Text size="sm">Delete “{agent.name}”? This permanently removes its runs and event history.</Text>,
        labels: { confirm: "Delete", cancel: "Cancel" },
        confirmProps: { color: "red" },
        onConfirm: () => del.mutate(),
      }),
  };
}
