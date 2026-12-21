import { isNotEmpty, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useEffect } from "react";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import type { AgentDetail } from "@/rpc/types";
import type { AgentService } from "@/services/AgentService";

type FormValues = { name: string };

export type AgentNameVM = ReturnType<typeof useAgentNameViewModel>;

/// The agent rename form. Save is live once the field is dirty; on success: refresh this agent + the
/// project and project list (project page and sidebar names), toast, and rebase dirtiness on the saved name.
export function useAgentNameViewModel(rpc: Rpc, agentService: AgentService, agent: AgentDetail) {
  const isOwner = useIsProjectOwner(rpc, agent.projectId);
  const form = useForm<FormValues>({
    initialValues: { name: agent.name },
    validate: { name: isNotEmpty("Name is required") },
  });
  // biome-ignore lint/correctness/useExhaustiveDependencies: rebase only when the stored name changes
  useEffect(() => {
    if (!form.isDirty()) {
      form.setValues({ name: agent.name });
      form.resetDirty({ name: agent.name });
    }
  }, [agent.name]);
  const rename = useMutation({
    mutationFn: (name: string) => agentService.rename(agent, name),
    onSuccess: (updated) => {
      notifications.show({ message: "Agent renamed" });
      form.setValues({ name: updated.name });
      form.resetDirty({ name: updated.name });
    },
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  return {
    isOwner,
    form,
    onSubmit: form.onSubmit((v) => {
      if (isOwner) {
        rename.mutate(v.name.trim());
      }
    }),
    dirty: form.isDirty(),
    saving: rename.isPending,
  };
}
