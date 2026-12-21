import { isNotEmpty, useForm } from "@mantine/form";
import { useDisclosure } from "@mantine/hooks";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import type { AddCustomSkillInput, CuratedSkill, CustomSkill, SetSkillEnabledInput } from "@/rpc/types";
import type { SkillService } from "@/services/SkillService";

/// One curated skill as the page shows it; `pending` while its switch is saving.
export type SkillRow = {
  key: string;
  name: string;
  author: string;
  summary: string;
  enabled: boolean;
  pending: boolean;
};

/// The curated skills of one team, a tab with the team's icon; rows in catalog order.
export type SkillGroup = { team: string; icon: string; rows: SkillRow[] };

/// One custom skill: its key and the GitHub folder it comes from.
export type CustomSkillRow = { key: string; source: string; href: string };

type AddForm = { url: string; name: string };

export type SkillsVM = ReturnType<typeof useSkillsViewModel>;

/// The Settings › Skills view — the org's skills library and, for admins, the switches and custom skills.
export function useSkillsViewModel(rpc: Rpc, skillService: SkillService) {
  const list = rpc.skills.list.useQuery({});
  const isAdmin = useIsAdmin();
  const [opened, { open, close }] = useDisclosure(false);
  const form = useForm<AddForm>({
    initialValues: { url: "", name: "" },
    validate: {
      url: isNotEmpty("Enter the GitHub repository URL"),
      name: isNotEmpty("Enter the skill's name"),
    },
  });

  const onError = (e: Error) => notifications.show({ color: "red", message: e.message });
  const setEnabled = useMutation({ mutationFn: (v: SetSkillEnabledInput) => skillService.setEnabled(v), onError });
  // The decline shows in the dialog, not as a toast.
  const addCustom = useMutation({ mutationFn: (v: AddCustomSkillInput) => skillService.addCustom(v) });
  const removeCustom = useMutation({ mutationFn: (key: string) => skillService.removeCustom(key), onError });

  const pendingKey = setEnabled.isPending ? setEnabled.variables.key : null;
  const groups = R.pipe(
    list.data?.curated ?? [],
    R.groupBy((s) => s.entry.team),
    R.entries(),
    R.map(([team, skills]) => mkSkillGroup(team, skills, pendingKey)),
  );
  const custom = R.map(list.data?.custom ?? [], mkCustomSkillRow);

  function openAdd() {
    form.reset();
    addCustom.reset();
    open();
  }

  function save(v: AddForm) {
    const input = { url: v.url.trim(), name: v.name.trim() };
    addCustom.mutate(input, {
      onSuccess: (skill) => {
        close();
        notifications.show({ message: `Added ${skill.key}` });
      },
    });
  }

  function remove(row: CustomSkillRow) {
    modals.openConfirmModal({
      title: `Remove ${row.key}?`,
      children: "The Assistant stops loading it from the next message.",
      labels: { confirm: "Remove", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: () =>
        removeCustom.mutate(row.key, { onSuccess: () => notifications.show({ message: `Removed ${row.key}` }) }),
    });
  }

  return {
    error: list.error?.message ?? null,
    loading: list.isPending,
    isAdmin,
    custom,
    customEmpty: list.data?.custom.length === 0,
    groups,
    toggle: (row: SkillRow, enabled: boolean) => setEnabled.mutate({ key: row.key, enabled }),
    remove,
    removing: removeCustom.isPending,
    addDialog: {
      opened,
      open: openAdd,
      close,
      form,
      save: form.onSubmit(save),
      error: addCustom.error?.message ?? null,
      busy: addCustom.isPending,
    },
  };
}

function mkSkillGroup(team: string, skills: CuratedSkill[], pendingKey: string | null): SkillGroup {
  return { team, icon: skills[0].entry.icon, rows: R.map(skills, (s) => mkSkillRow(s, pendingKey)) };
}

function mkSkillRow(skill: CuratedSkill, pendingKey: string | null): SkillRow {
  const { key, name, author, summary } = skill.entry;
  return { key, name, author, summary, enabled: skill.enabled, pending: key === pendingKey };
}

function mkCustomSkillRow(skill: CustomSkill): CustomSkillRow {
  const { owner, repo, path } = skill.location;
  const source = R.filter([owner, repo, path], (s) => s !== "").join("/");
  return { key: skill.key, source, href: `https://github.com/${owner}/${repo}/tree/HEAD/${path}` };
}
