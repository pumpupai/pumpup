import { useForm } from "@mantine/form";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useEffect, useMemo } from "react";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import { backendConfig } from "@/infra/backend";
import type { AgentDetail, Encoding, Schedule, WebhookAuth, WebhookView } from "@/rpc/types";
import type { AgentService } from "@/services/AgentService";
import { nextRunLine, summarize } from "./scheduleRecurrence";

/// What the card shows for an existing schedule — computed once so the view branches on one value.
type ScheduleItem = {
  /// The cron in English ("At 09:00 AM, Monday through Friday").
  summary: string;
  zone: string;
  nextRun: string;
  /// The runs' input data pretty-printed; null when empty so the card can skip it.
  data: string | null;
  /// The runs' input text; null when empty so the card can skip it.
  text: string | null;
};

/// How a call to the webhook URL authenticates, as the mode control's value.
export type WebhookMode = WebhookAuth["type"];

/// The webhook mode form; the fields a mode doesn't use are ignored on save.
type WebhookValues = {
  mode: WebhookMode;
  header: string;
  encoding: Encoding;
  prefix: string;
  secret: string;
  eventIdHeader: string;
};

export type AgentTriggersVM = ReturnType<typeof useAgentTriggersViewModel>;

/// The Triggers section — the schedule as a read-only summary card, and the webhook: on or off, its URL and its mode.
/// Only the owner changes the webhook; members see it read-only.
export function useAgentTriggersViewModel(rpc: Rpc, agentService: AgentService, detail: AgentDetail) {
  const { id, webhookToken, webhookAuth } = detail;
  const schedule = detail.schedule ?? null;
  const isOwner = useIsProjectOwner(rpc, detail.projectId);

  // Read once: the `systemInfo` getter logs on every access.
  const webhookUrl = useMemo(
    () =>
      webhookToken ? `${backendConfig.systemInfo.backendDomain}/api/webhooks/trigger/${id}/${webhookToken}` : null,
    [id, webhookToken],
  );

  const form = useForm<WebhookValues>({
    initialValues: mkValues(webhookAuth),
    validate: {
      header: (v, values) => (values.mode === "Hmac" && !v.trim() ? "Enter the signature header" : null),
      secret: (v, values) => validateSecret(values.mode, v),
    },
  });
  // biome-ignore lint/correctness/useExhaustiveDependencies: rebase only when the saved mode changes
  useEffect(() => {
    if (!form.isDirty()) {
      const values = mkValues(webhookAuth);
      form.setValues(values);
      form.resetDirty(values);
    }
  }, [JSON.stringify(webhookAuth)]);

  const onError = (e: { message: string }) => notifications.show({ color: "red", message: e.message });
  const setEnabled = useMutation({ mutationFn: (on: boolean) => agentService.setWebhookEnabled(detail, on), onError });
  const setAuth = useMutation({
    mutationFn: (auth: WebhookAuth) => agentService.setWebhookAuth(detail, auth),
    onSuccess: onAuthSaved,
    onError,
  });

  /// After a save the form rebases on the saved mode, with the secret field empty again.
  function onAuthSaved(updated: AgentDetail) {
    const values = mkValues(updated.webhookAuth);
    form.setValues(values);
    form.resetDirty(values);
    notifications.show({ message: "Webhook saved" });
  }

  /// Turn the webhook on at once, or off after a confirm: off kills the URL for good.
  function toggleEnabled(on: boolean) {
    if (on) {
      setEnabled.mutate(true);
    } else {
      modals.openConfirmModal({
        title: "Turn off this webhook?",
        children:
          "Calls to the current URL will no longer start runs. If you turn it back on later, you'll get a new URL to give to your sender.",
        labels: { confirm: "Turn off", cancel: "Cancel" },
        confirmProps: { color: "red" },
        onConfirm: () => setEnabled.mutate(false),
      });
    }
  }

  const mode = form.getValues().mode;
  return {
    card: schedule ? toCard(schedule) : null,
    isOwner,
    enabled: webhookToken !== null,
    webhookUrl,
    form,
    modeHint: mkModeHint(mode),
    showStandardLink: mode === "StandardWebhooks",
    showEventIdHeader: mode === "Open" || mode === "Hmac",
    showHmac: mode === "Hmac",
    showSecret: isOwner && (mode === "Hmac" || mode === "StandardWebhooks"),
    dirty: form.isDirty(),
    saving: setAuth.isPending,
    toggling: setEnabled.isPending,
    toggleEnabled,
    onSubmit: form.onSubmit((v) => setAuth.mutate(mkWebhookAuth(v))),
  };
}

/// One line under the mode control on what the mode means for the sender.
function mkModeHint(mode: WebhookMode): string {
  switch (mode) {
    case "ApiKey":
      return "Each call sends an organization API key.";
    case "Open":
      return "Anyone with the URL can start a run.";
    case "Hmac":
      return "The sender signs each request with a shared secret.";
    case "StandardWebhooks":
      return "For senders such as Clerk or Resend.";
  }
}

function toCard(s: Schedule): ScheduleItem {
  return {
    summary: summarize(s.cron),
    zone: s.zone,
    nextRun: nextRunLine(s),
    data: R.isEmpty(s.data) ? null : JSON.stringify(s.data, null, 2),
    text: s.text || null,
  };
}

/// The form's values for the saved mode; the secret is never sent back, so it starts empty.
function mkValues(view: WebhookView): WebhookValues {
  const blank: WebhookValues = {
    mode: "ApiKey",
    header: "",
    encoding: "HEX",
    prefix: "",
    secret: "",
    eventIdHeader: "",
  };
  switch (view.type) {
    case "ApiKeyView":
      return blank;
    case "OpenView":
      return { ...blank, mode: "Open", eventIdHeader: view.eventIdHeader ?? "" };
    case "HmacView":
      return {
        ...blank,
        mode: "Hmac",
        header: view.header,
        encoding: view.encoding,
        prefix: view.prefix,
        eventIdHeader: view.eventIdHeader ?? "",
      };
    case "StandardWebhooksView":
      return { ...blank, mode: "StandardWebhooks" };
  }
}

/// The secret is needed on every save of a signed mode; a Standard Webhooks one starts with `whsec_`.
function validateSecret(mode: WebhookMode, secret: string): string | null {
  switch (mode) {
    case "Hmac":
      return secret.trim() ? null : "Paste the signing secret";
    case "StandardWebhooks":
      return secret.trim().startsWith("whsec_") ? null : "Paste the signing secret, which starts with whsec_";
    case "ApiKey":
    case "Open":
      return null;
  }
}

/// The form's values as the mode to save; a blank event id header means none.
function mkWebhookAuth(v: WebhookValues): WebhookAuth {
  const eventIdHeader = v.eventIdHeader.trim() || null;
  switch (v.mode) {
    case "ApiKey":
      return { type: "ApiKey" };
    case "Open":
      return { type: "Open", eventIdHeader };
    case "Hmac":
      return {
        type: "Hmac",
        header: v.header.trim(),
        encoding: v.encoding,
        prefix: v.prefix,
        secret: v.secret.trim(),
        eventIdHeader,
      };
    case "StandardWebhooks":
      return { type: "StandardWebhooks", secret: v.secret.trim() };
  }
}
