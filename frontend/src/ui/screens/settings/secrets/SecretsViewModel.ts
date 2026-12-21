import { hasLength, matches, useForm } from "@mantine/form";
import { useDisclosure } from "@mantine/hooks";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";
import type { ObjectId } from "@/rpc/runtime";
import type { SecretCreateInput, SecretRotateInput, SecretRow } from "@/rpc/types";
import type { SecretService } from "@/services/SecretService";
import { relative } from "@/ui/common/time";

/// One secret as the page shows it; the value never reaches the SPA.
export type SecretCard = { id: ObjectId; name: string; byline: string };

type SecretForm = { name: string; value: string };

export type SecretsVM = ReturnType<typeof useSecretsViewModel>;

/// The Settings › Secrets view — the org's secret names and, for admins, add, rotate and delete.
export function useSecretsViewModel(rpc: Rpc, secretService: SecretService) {
  const list = rpc.secrets.list.useQuery({});
  const isAdmin = useIsAdmin();
  const [opened, { open, close }] = useDisclosure(false);
  // The secret the dialog rotates; null when it adds one.
  const [rotating, setRotating] = useState<SecretCard | null>(null);
  // Same rules as the backend's `Secret` constraints.
  const form = useForm<SecretForm>({
    initialValues: { name: "", value: "" },
    validate: {
      name: matches(/^[A-Z][A-Z0-9_]*$/, "Use capital letters, digits and underscores, starting with a letter"),
      value: hasLength({ min: 8, max: 4096 }, "Enter a value of 8 to 4096 characters"),
    },
  });

  const onError = (e: Error) => notifications.show({ color: "red", message: e.message });
  const create = useMutation({ mutationFn: (v: SecretCreateInput) => secretService.create(v), onError });
  const rotate = useMutation({ mutationFn: (v: SecretRotateInput) => secretService.rotate(v), onError });
  const del = useMutation({ mutationFn: (id: ObjectId) => secretService.delete(id), onError });

  const cards = list.data ? R.map(list.data.items, mkSecretCard) : [];

  function openAdd() {
    setRotating(null);
    form.reset();
    open();
  }

  function openRotate(card: SecretCard) {
    setRotating(card);
    form.reset();
    form.setFieldValue("name", card.name);
    open();
  }

  /// After a write: close the dialog, confirm.
  function finish(message: string) {
    close();
    notifications.show({ message });
  }

  function save(values: SecretForm) {
    if (rotating) {
      const input = { id: rotating.id, value: values.value };
      rotate.mutate(input, { onSuccess: () => finish(`Rotated ${rotating.name}`) });
    } else {
      create.mutate(values, { onSuccess: () => finish(`Added ${values.name}`) });
    }
  }

  function remove(card: SecretCard) {
    modals.openConfirmModal({
      title: `Delete ${card.name}?`,
      children: `Scripts that read $${card.name} stop working from the next agent turn.`,
      labels: { confirm: "Delete", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: () => del.mutate(card.id, { onSuccess: () => finish(`Deleted ${card.name}`) }),
    });
  }

  return {
    error: list.error?.message ?? null,
    loading: list.isPending,
    empty: list.data?.items.length === 0,
    cards,
    isAdmin,
    busy: create.isPending || rotate.isPending || del.isPending,
    dialog: {
      opened,
      close,
      title: rotating ? `Rotate ${rotating.name}` : "Add secret",
      submitLabel: rotating ? "Rotate" : "Add",
      rotating: rotating !== null,
    },
    form,
    openAdd,
    openRotate,
    save: form.onSubmit(save),
    remove,
  };
}

function mkSecretCard(row: SecretRow): SecretCard {
  const byline = `Set by ${row.updatedByName ?? "a former member"} · ${relative(row.updatedAt)}`;
  return { id: row.id, name: row.name, byline };
}
