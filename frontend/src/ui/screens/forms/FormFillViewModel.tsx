import { Anchor, Stack, Text } from "@mantine/core";
import { useField, useForm } from "@mantine/form";
import { useLocalStorage } from "@mantine/hooks";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useEffect } from "react";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { routes } from "@/routes";
import { objectId } from "@/rpc/runtime";
import type { RunDetail, RunSubmitFormInput } from "@/rpc/types";
import type { ProjectService } from "@/services/ProjectService";
import type { RunService } from "@/services/RunService";
import { dropEmpty, emptyValue, type FieldForm, useFieldUploads, validator } from "@/ui/screens/agents/fieldForm";

/// What "Share" shows: the owner's switch (and the link while on), a member's link, or that there is none.
export type ShareState =
  | { type: "Owner"; publicUrl: string | null }
  | { type: "Member"; publicUrl: string }
  | { type: "NoLink" };

export type FormFillVM = ReturnType<typeof useFormFillViewModel>;

/// One project form's fill page: a control per field plus the notes box. Submit starts a run of the form's agent, then
/// opens it, or with "Submit another" on clears the form for the next entry. "Share" holds its public link. The form
/// comes off `projects.get`.
export function useFormFillViewModel(
  rpc: Rpc,
  runService: RunService,
  projectService: ProjectService,
  projectId: string,
  formId: string,
) {
  const [, navigate] = useLocation();
  const projectQuery = rpc.projects.get.useQuery({ id: objectId(projectId) });
  const formRow = projectQuery.data?.forms.find((f) => f.id === formId) ?? null;
  const fields = formRow?.fields ?? [];
  const isOwner = useIsProjectOwner(rpc, objectId(projectId));
  const setPublic = useMutation({
    mutationFn: (on: boolean) => projectService.setFormPublic(objectId(projectId), objectId(formId), on),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  /// Turn the form's public link on, or off after a confirm: off kills the link for good.
  function togglePublic(on: boolean) {
    if (on) {
      setPublic.mutate(true);
    } else {
      modals.openConfirmModal({
        title: "Turn off the public link?",
        children: "The current link stops working. Turning it on again makes a new link.",
        labels: { confirm: "Turn off", cancel: "Cancel" },
        confirmProps: { color: "red" },
        onConfirm: () => setPublic.mutate(false),
      });
    }
  }

  const form = useForm<Record<string, unknown>>({
    // the rules are read per submit, so they follow the fields once `projects.get` lands
    validate: R.mapToObj(fields, (f) => [f.id, validator(f)]),
    transformValues: dropEmpty,
  });
  // Seed every field once the form arrives, so each control is controlled from then on.
  useEffect(() => {
    if (formRow && !form.initialized) {
      form.initialize(R.mapToObj(formRow.fields, (f) => [f.id, emptyValue(f)]));
    }
  }, [formRow, form]);
  const notes = useField({ initialValue: "" });
  const uploads = useFieldUploads(form);
  // The viewer's last choice for this form, kept in this browser only.
  const [another, setAnother] = useLocalStorage({
    key: `pumpup:submit-another:${formId}`,
    defaultValue: false,
    getInitialValueInEffect: false,
  });

  const openRun = (run: RunDetail) => navigate(routes.run(projectId, run.agentId, run.id));
  const submitForm = useMutation({
    mutationFn: (input: RunSubmitFormInput) => runService.submitForm(input),
    onSuccess: (run) => {
      showCreated(run, another);
      if (another) {
        form.reset();
        notes.reset();
      } else {
        openRun(run);
      }
    },
    onError: (e) => notifications.show({ color: "red", message: `Couldn't submit the form: ${e.message}` }),
  });

  /// The created-run toast; `withLink` adds "Open run", for when the page stays on the form.
  function showCreated(run: RunDetail, withLink: boolean) {
    const id = `run-created-${run.id}`;
    const text = `Run “${run.name}” created`;
    function openFromToast() {
      notifications.hide(id);
      openRun(run);
    }
    const link = withLink && (
      <Anchor component="button" onClick={openFromToast} size="sm">
        Open run
      </Anchor>
    );
    const message = (
      <Stack align="flex-start" gap={4}>
        <Text size="sm">{text}</Text>
        {link}
      </Stack>
    );
    notifications.show({ id, message });
  }

  /// <form onSubmit>: Mantine validates, drops empty controls, and the answers go with the trimmed notes.
  const submit = form.onSubmit((answers) =>
    submitForm.mutate({ formId: objectId(formId), answers, notes: notes.getValue().trim() }),
  );

  const fieldForm: FieldForm = { form, suggestions: {}, ...uploads };
  const publicUrl = formRow?.publicToken ? `${location.origin}/public/f/${formRow.publicToken}` : null;
  return {
    ...fieldForm,
    formRow,
    crumbs: [
      { label: projectQuery.data?.name ?? "Project", href: routes.project(projectId) },
      { label: "Forms", href: routes.projectForms(projectId) },
      { label: formRow?.name ?? "Form" },
    ],
    loading: projectQuery.isPending,
    fields,
    notes,
    another,
    setAnother,
    submitting: submitForm.isPending,
    submit,
    /// Share: the owner turns the public link on or off; every member can copy it while it is on.
    share: mkShareState(isOwner, publicUrl),
    togglePublic,
    savingPublic: setPublic.isPending,
  };
}

/// The owner always gets the switch; a member gets the link while there is one.
function mkShareState(isOwner: boolean, publicUrl: string | null): ShareState {
  if (isOwner) {
    return { type: "Owner", publicUrl };
  }
  return publicUrl ? { type: "Member", publicUrl } : { type: "NoLink" };
}
