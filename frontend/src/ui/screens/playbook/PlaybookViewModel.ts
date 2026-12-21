import { useQueries } from "@tanstack/react-query";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useOpenChatWith } from "@/hooks/useOpenChatWith";
import { rpcQueryOptions } from "@/infra/rpcQueries";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import { objectId } from "@/rpc/runtime";
import type { AgentDetail, FormRow, Step, StepGroup } from "@/rpc/types";
import { scheduleLabel } from "@/ui/screens/agents/scheduleRecurrence";

/// One way an agent's runs start, as a badge: its schedule, its webhook, or a form, which links to its fill page.
export type PlaybookTrigger = {
  key: string;
  kind: "schedule" | "webhook" | "form";
  label: string;
  href: string | null;
};

/// One agent: its name, how its runs start (empty when only by hand or by another agent), and what it does (`""` until
/// first written).
export type PlaybookAgent = {
  key: string;
  name: string;
  triggers: PlaybookTrigger[];
  description: string;
  /// Its workflow's steps in declared order, each with its board group.
  steps: PlaybookStep[];
  /// The agent's own page, behind the card's quiet "Full instructions and runs" footer.
  detailHref: string;
};

/// One step of an agent's workflow: its name, its board group (for the group's glyph) and its checklist template.
/// `href` is the agent's Board, scrolled to the step's column; `runs` is how many of its runs sit in the step.
export type PlaybookStep = {
  id: string;
  label: string;
  group: StepGroup;
  checklist: string[];
  href: string;
  runs: number;
};

export type PlaybookVM = ReturnType<typeof usePlaybookViewModel>;

/// The project's Agents page: what the project does and its shared instructions, then a card per agent with its face,
/// how its runs start, what it does and its steps, each with how many runs sit in it. One `agents.get` per agent, for
/// its webhook and steps, and one `runs.list` for the project, for the counts.
export function usePlaybookViewModel(rpc: Rpc, chatComposer: ChatComposer, projectId: string) {
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const project = projectQuery.data ?? null;
  const agentQueries = useQueries({
    queries: (project?.agents ?? []).map((a) => rpcQueryOptions("agents.get", rpc.agents.get.query, { id: a.id })),
  });
  const runsQuery = rpc.runs.list.useQuery({
    projectId: objectId(projectId),
    agentId: null,
    status: null,
    parentRunId: null,
  });
  // Runs per agent and step, as the agent's Board counts its columns: every run, whatever its status.
  const runCounts = R.countBy(runsQuery.data?.items ?? [], (r) => stepKey(r.agentId, r.currentStepId));
  const agents = agentQueries.flatMap((q) =>
    q.data ? [mkAgent(projectId, q.data, project?.forms ?? [], runCounts)] : [],
  );
  const chat = useOpenChatWith(rpc, chatComposer, objectId(projectId));
  return {
    project,
    loading: projectQuery.isPending,
    /// What the project does, in the card above the agents; a placeholder until the summary is first written.
    description: project?.summary || "No description yet.",
    /// The project's Settings, which hold the instructions every agent reads.
    sharedInstructionsHref: routes.projectSettings(projectId),
    agents,
    /// The project has no agents yet. Read off the project, so it never flashes while the agents load.
    noAgents: project?.agents.length === 0,
    /// "Edit with Assistant": the chat opens with a request started in its box. The owner's.
    canChat: chat.canChat,
    editPlaybook: () => chat.openWith("Help me change my agents: "),
  };
}

function mkAgent(
  projectId: string,
  agent: AgentDetail,
  forms: FormRow[],
  runCounts: Record<string, number>,
): PlaybookAgent {
  return {
    key: agent.id,
    name: agent.name,
    triggers: mkTriggers(projectId, agent, forms),
    description: agent.summary || "No description yet.",
    steps: agent.steps.steps.map((step) =>
      mkStep(projectId, agent.id, step, runCounts[stepKey(agent.id, step.id)] ?? 0),
    ),
    detailHref: routes.agent(projectId, agent.id),
  };
}

/// One step as its tag, with how many of the agent's runs sit in it.
function mkStep(projectId: string, agentId: string, step: Step, runs: number): PlaybookStep {
  const href = routes.agentProgressStep(projectId, agentId, step.id);
  return { id: step.id, label: step.label, group: step.group, checklist: step.checklist, href, runs };
}

/// The key a run's count is filed under: its agent and its step (step ids are only unique within an agent).
function stepKey(agentId: string, stepId: string): string {
  return `${agentId}/${stepId}`;
}

/// Its schedule, its webhook and the forms that start it, whichever it has.
function mkTriggers(projectId: string, agent: AgentDetail, forms: FormRow[]): PlaybookTrigger[] {
  const schedule: PlaybookTrigger[] = agent.schedule
    ? [
        {
          key: "schedule",
          kind: "schedule",
          label: scheduleLabel(agent.schedule),
          href: null,
        },
      ]
    : [];
  const webhook: PlaybookTrigger[] = agent.webhookToken
    ? [{ key: "webhook", kind: "webhook", label: "Webhook", href: null }]
    : [];
  const agentForms = forms
    .filter((f) => f.agentId === agent.id)
    .map(
      (f): PlaybookTrigger => ({ key: f.id, kind: "form", label: f.name, href: routes.projectForm(projectId, f.id) }),
    );
  return [...schedule, ...webhook, ...agentForms];
}
