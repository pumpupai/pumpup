import { useForm } from "@mantine/form";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import type { ObjectId } from "@/rpc/runtime";
import type { McpConnectionRow, McpProvider, McpReplaceHeaderInput } from "@/rpc/types";
import type { McpService } from "@/services/McpService";
import { HEADER_DEFAULTS, HEADER_RULES, type HeaderValues, mkHeader } from "./ConnectPickerViewModel";
import { type ConnectionCard, mkConnectionCard } from "./connectionCard";
import { openConsentPopup } from "./consentPopup";

export type Reconnect = ReturnType<typeof useReconnect>;

/// The admin's retry of a connection that is not live, shared by Settings and the project's Connections page.
export function useReconnect(mcpService: McpService, providers: McpProvider[]) {
  const [replacing, setReplacing] = useState<ConnectionCard | null>(null);
  const headerForm = useForm({ initialValues: HEADER_DEFAULTS, validate: HEADER_RULES });

  const reconnect = useMutation({
    mutationFn: (id: ObjectId) => mcpService.reconnect(id),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  const replaceHeader = useMutation({
    mutationFn: (input: McpReplaceHeaderInput) => mcpService.replaceHeader(input),
    onSuccess: onHeaderReplaced,
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  /// An OAuth connection goes back through the consent screen; a header one opens the new-key form.
  function retry(card: ConnectionCard) {
    if (card.oauth) {
      startReconnect(card);
    } else {
      setReplacing(card);
    }
  }

  /// The popup opens on the click, and the provider's URL follows; the row updates when the connection goes live.
  function startReconnect(card: ConnectionCard) {
    openConsentPopup()?.follow(reconnect.mutateAsync(card.id));
  }

  function saveHeader(values: HeaderValues) {
    if (replacing) {
      replaceHeader.mutate({ id: replacing.id, header: mkHeader(values) });
    }
  }

  function onHeaderReplaced(row: McpConnectionRow) {
    closeReplace();
    notifications.show({ color: "green", message: `Reconnected ${mkConnectionCard(providers, row).name}` });
  }

  function closeReplace() {
    setReplacing(null);
    headerForm.reset();
  }

  return {
    busy: reconnect.isPending || replaceHeader.isPending,
    retry,
    replace: {
      opened: replacing !== null,
      title: `Reconnect ${replacing?.name}`,
      form: headerForm,
      save: headerForm.onSubmit(saveHeader),
      saving: replaceHeader.isPending,
      close: closeReplace,
    },
  };
}
