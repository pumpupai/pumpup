import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useOpenChatWith } from "@/hooks/useOpenChatWith";
import type { ChatComposer } from "@/models/ChatComposer";
import { routes } from "@/routes";
import { type ObjectId, objectId } from "@/rpc/runtime";
import type { AgentRow, FormRow } from "@/rpc/types";

/// One form: what it is for, the agent it starts, its fill page, and whether it has a public link.
export type FormTrigger = {
  id: ObjectId;
  name: string;
  description: string;
  /// "Starts Refunds".
  note: string;
  href: string;
  /// It has a public link; the form's page shares it.
  isPublic: boolean;
};

export type FormsVM = ReturnType<typeof useFormsViewModel>;

/// The project's Forms page: a card per form, each opening its fill page.
export function useFormsViewModel(rpc: Rpc, chatComposer: ChatComposer, projectId: string) {
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const project = projectQuery.data ?? null;
  const agentsById = R.indexBy(project?.agents ?? [], (a) => a.id);
  const chat = useOpenChatWith(rpc, chatComposer, objectId(projectId));
  const forms = (project?.forms ?? []).map((f) => mkFormRow(projectId, f, agentsById[f.agentId]));
  return {
    project,
    loading: projectQuery.isPending,
    forms,
    noForms: forms.length === 0,
    /// "Edit with Assistant": the chat opens with a request started in its box. The owner's.
    canChat: chat.canChat,
    editForms: () => chat.openWith("Help me change this project's forms: "),
  };
}

/// A form: its name and description, the agent it starts, its fill page, and its public link.
function mkFormRow(projectId: string, form: FormRow, agent: AgentRow): FormTrigger {
  return {
    id: form.id,
    name: form.name,
    description: form.description,
    note: `Starts ${agent.name}`,
    href: routes.projectForm(projectId, form.id),
    isPublic: form.publicToken !== null,
  };
}
