import { isNotEmpty, useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useCurrentUser } from "@/hooks/useCurrentUser";
import type { ChatComposer } from "@/models/ChatComposer";
import type { ChatTurns } from "@/models/ChatTurns";
import { NEW_PROJECT_IDEA_PARAM, routes } from "@/routes";
import type { CuratedSkill } from "@/rpc/types";
import type { ProjectService } from "@/services/ProjectService";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { useStarters } from "@/ui/common/hooks/useStarters";

/// The name a project built from the user's own idea starts with; the chat can rename it.
const OWN_IDEA_NAME = "New project";

type FormValues = { text: string };

/// Questions a new user can send in one click, above the message box: what the product does, a guided interview, and
/// an idea fitted to their business.
const STARTERS = ["What can I do with Pump Up?", "Ask me about my manual work", "Suggest an agent for my business"];

/// The author of the skills offered as cards.
const CARD_AUTHOR = "Pump Up";

/// An enabled Pump Up skill as a card; a click builds a project with it. `starting` while that project is being made.
export type SkillCard = {
  key: string;
  name: string;
  summary: string;
  icon: string;
  starting: boolean;
  onUse: () => void;
};

export type NewProjectVM = ReturnType<typeof useNewProjectViewModel>;

/// The new-project page, a blank project chat: build from the first message.
export function useNewProjectViewModel(
  rpc: Rpc,
  assistantChat: ChatTurns,
  chatComposer: ChatComposer,
  projectService: ProjectService,
) {
  const [, navigate] = useLocation();
  const user = useCurrentUser();
  const queryFilters = useQueryFilters();
  // Hidden from the start when the marketing site sent an idea: the box already holds the user's text.
  const starters = useStarters(STARTERS, (text) => onSubmit({ text }), queryFilters.get(NEW_PROJECT_IDEA_PARAM) !== "");
  const form = useForm<FormValues>({
    mode: "uncontrolled",
    /// The idea the marketing site sent, if any; the user still presses Build.
    initialValues: { text: queryFilters.get(NEW_PROJECT_IDEA_PARAM) },
    validate: { text: isNotEmpty("Say what the agent should do") },
    // Typing hides the starters, as in the project chat, so a click on one can't throw the typed text away.
    onValuesChange: starters.hide,
  });
  const skills = rpc.skills.list.useQuery({});
  // The card whose project is being made.
  const [startingKey, setStartingKey] = useState<string | null>(null);
  const create = useMutation({ mutationFn: (name: string) => projectService.create(name) });
  async function onSubmit(v: FormValues) {
    try {
      const project = await create.mutateAsync(OWN_IDEA_NAME);
      assistantChat.send(project.id, v.text.trim());
      // the idea is used up: Back from the chat must not offer it again for a second project
      queryFilters.set({ [NEW_PROJECT_IDEA_PARAM]: null });
      navigate(routes.project(project.id));
    } catch (e) {
      showError(e);
    }
  }

  function startFromSkill(skill: CuratedSkill) {
    setStartingKey(skill.entry.key);
    const text = `Build a project with the ${skill.entry.name} skill (${skill.entry.key}).`;
    void onSubmit({ text }).finally(() => setStartingKey(null));
  }

  const cards = R.pipe(
    skills.data?.curated ?? [],
    R.filter((s) => s.enabled && s.entry.author === CARD_AUTHOR),
    R.map((s) => mkSkillCard(s, s.entry.key === startingKey, () => startFromSkill(s))),
  );

  return {
    /// The page's question, by the user's first name when the auth provider has one.
    title: user?.firstName ? `What shall we automate, ${user.firstName}?` : "What shall we automate?",
    form,
    onSubmit: form.onSubmit(onSubmit),
    onFocusChange: (focused: boolean) => chatComposer.setFocused(focused),
    /// The starters over the message box, as the project chat's: each sends its question as the first message.
    starters: starters.suggestions,
    /// The starters show until hidden or while the project is being made.
    startersOpen: !starters.hidden && !create.isPending,
    /// The tray's x: hides the starters until the page opens again.
    hideStarters: starters.hide,
    creating: create.isPending,
    cards,
  };
}

function mkSkillCard(skill: CuratedSkill, starting: boolean, onUse: () => void): SkillCard {
  const { key, name, summary, icon } = skill.entry;
  return { key, name, summary, icon, starting, onUse };
}

function showError(e: unknown) {
  notifications.show({ color: "red", message: e instanceof Error ? e.message : String(e) });
}
