import { useForm } from "@mantine/form";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import { useLocation } from "wouter";
import { routes } from "@/routes";
import type { AgentDetail } from "@/rpc/types";
import type { NewRun, RunService } from "@/services/RunService";
import { isJsonObject } from "@/ui/common/jsonValidators";
import { minute } from "@/ui/common/time";

type FormValues = { name: string; text: string; data: string; files: File[] };

export type StartRunVM = ReturnType<typeof useStartRunViewModel>;

/// The create-manual-run form: an optional name and the run's input — the request text, the data as JSON,
/// and files. On success: refresh the board, toast, close, and open the new session.
export function useStartRunViewModel(runService: RunService, agent: AgentDetail) {
  const [, navigate] = useLocation();
  const form = useForm<FormValues>({
    initialValues: { name: "", text: "", data: "{}", files: [] },
    validate: { data: isJsonObject("Must be a JSON object") },
  });
  const start = useMutation({
    mutationFn: (v: FormValues) => runService.create(agent, mkNewRun(agent, v)),
    onSuccess: (created) => {
      notifications.show({ message: `Run “${created.name}” created` });
      modals.closeAll();
      navigate(routes.run(agent.projectId, agent.id, created.id));
    },
    onError: (e) => notifications.show({ color: "red", message: `Couldn't create the run: ${e.message}` }),
  });

  return {
    form,
    onSubmit: form.onSubmit((v) => start.mutate(v)),
    creating: start.isPending,
  };
}

/// The form's values as the run to create.
function mkNewRun(agent: AgentDetail, v: FormValues): NewRun {
  return { name: mkRunName(agent, v), data: JSON.parse(v.data), text: v.text.trim(), files: v.files };
}

/// The run's name: the field as typed, or "<agent> - <now to the minute>" when left blank.
function mkRunName(agent: AgentDetail, v: FormValues): string {
  return v.name.trim() || `${agent.name} - ${minute(new Date().toISOString())}`;
}
