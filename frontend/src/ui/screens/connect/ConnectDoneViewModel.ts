import { useMutation } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import type { ProjectService } from "@/services/ProjectService";
import { useQueryFilters } from "@/ui/common/hooks/useQueryFilters";
import { type PendingAdd, takePendingAdd } from "@/ui/common/mcp/consentPopup";

export type ConnectDoneVM = ReturnType<typeof useConnectDoneViewModel>;

/// Where an MCP consent lands, inside its popup: adds the connection to the project it was started from, then closes.
export function useConnectDoneViewModel(projectService: ProjectService) {
  const error = useQueryFilters().get("error");
  const [pending] = useState(takePendingAdd);
  // the backend has made the connection live; a denied consent adds nothing
  const add = error ? null : pending;
  const addConnection = useMutation({
    mutationFn: (v: PendingAdd) => projectService.addConnection(v.projectId, v.connectionId),
    onSuccess: () => window.close(),
  });

  // biome-ignore lint/correctness/useExhaustiveDependencies: runs once, on the landing
  useEffect(() => {
    if (add) {
      addConnection.mutate(add);
    } else if (!error) {
      window.close();
    }
  }, []);

  return {
    title: error ? "Connection not completed" : "Connected",
    message: error ?? mkAddMessage(addConnection.error?.message ?? null),
  };
}

/// The popup stays open on a failed add, so the message says where to add the connection instead.
function mkAddMessage(addError: string | null): string {
  return addError
    ? `Connected, but not added to the project: ${addError}. Add it from in this workspace.`
    : "You can close this window.";
}
