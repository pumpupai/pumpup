import { notifications } from "@mantine/notifications";
import { useMutation, useQueries } from "@tanstack/react-query";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { useOpenChatWith } from "@/hooks/useOpenChatWith";
import { rpcQueryOptions } from "@/infra/rpcQueries";
import type { ChatComposer } from "@/models/ChatComposer";
import { objectId } from "@/rpc/runtime";
import type { AgentDetail, AgentRow, Schedule } from "@/rpc/types";
import type { AgentService } from "@/services/AgentService";
import { scheduleLabel } from "@/ui/screens/agents/scheduleRecurrence";

/// A schedule as a row: when it fires, and the agent it starts.
export type ScheduleTrigger = {
  key: string;
  /// The schedule in words, " · Paused" when off.
  label: string;
  /// The agent it starts: "Starts Refunds".
  note: string;
};

export type TriggersVM = ReturnType<typeof useTriggersViewModel>;

/// The project's Triggers page, a section per kind: the schedules, then each agent's webhook, which the owner
/// turns on here. Webhooks need one `agents.get` per agent, as `AgentRow` has no webhook.
export function useTriggersViewModel(
  rpc: Rpc,
  chatComposer: ChatComposer,
  agentService: AgentService,
  projectId: string,
) {
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const project = projectQuery.data ?? null;
  const agentQueries = useQueries({
    queries: (project?.agents ?? []).map((a) => rpcQueryOptions("agents.get", rpc.agents.get.query, { id: a.id })),
  });
  const agents = agentQueries.flatMap((q) => (q.data ? [q.data] : []));
  const isOwner = useIsProjectOwner(rpc, objectId(projectId));
  const chat = useOpenChatWith(rpc, chatComposer, objectId(projectId));
  const enable = useMutation({
    mutationFn: (agent: AgentDetail) => agentService.setWebhookEnabled(agent, true),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  const withoutWebhook = agents.filter((a) => !a.webhookToken);
  const schedules = (project?.agents ?? []).flatMap((a) => (a.schedule ? [mkScheduleRow(a, a.schedule)] : []));
  const webhooks = agents.filter((a) => a.webhookToken);
  return {
    project,
    loading: projectQuery.isPending,
    /// Each agent's schedule.
    schedules,
    noSchedules: schedules.length === 0,
    /// The agents with a webhook on, each shown as its webhook card (URL, how a call authenticates, off switch).
    webhooks,
    noWebhooks: webhooks.length === 0,
    /// "Add webhook" shows for the owner while an agent has none; its menu names those agents.
    canAddWebhook: isOwner && withoutWebhook.length > 0,
    webhookChoices: withoutWebhook.map((a) => ({
      id: a.id,
      name: a.name,
      onAdd: () => enable.mutate(a),
    })),
    addingWebhook: enable.isPending,
    /// "Edit with Assistant" on Schedules: the chat opens with a request started in its box. The owner's.
    canChat: chat.canChat,
    editSchedules: () => chat.openWith("Help me change my agents' schedules: "),
  };
}

/// A schedule: when it fires ("Paused" when it is off), with the agent it starts under it.
function mkScheduleRow(agent: AgentRow, schedule: Schedule): ScheduleTrigger {
  return {
    key: `schedule-${agent.id}`,
    label: scheduleLabel(schedule),
    note: `Starts ${agent.name}`,
  };
}
