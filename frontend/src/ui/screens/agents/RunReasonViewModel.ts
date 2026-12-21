import { useForm } from "@mantine/form";
import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import type { RunDetail } from "@/rpc/types";
import type { RunService } from "@/services/RunService";

export type RunReasonKind = "stop" | "resume";
type FormValues = { reason: string };

/// The two reason modals differ only in copy and the `RunService` method; both take the run and the reason.
export const KINDS = {
  stop: {
    title: "Stop run",
    placeholder: "Optional — why the run is being stopped",
    color: "red",
    done: "stopped",
    verb: "stop",
    action: "stop",
  },
  resume: {
    title: "Resume run",
    placeholder: "Optional — a note for the agent on how to proceed",
    color: undefined,
    done: "resumed",
    verb: "resume",
    action: "resume",
  },
} as const;

export type RunReasonVM = ReturnType<typeof useRunReasonViewModel>;

/// The stop / resume form — an optional reason, recorded on the run (stop) or as a human note the agent
/// reads next turn (resume). On success: refresh the run, the lists, and the thread, toast, close.
export function useRunReasonViewModel(runService: RunService, kind: RunReasonKind, detail: RunDetail) {
  const { title, placeholder, color, done, verb, action } = KINDS[kind];
  const form = useForm<FormValues>({ initialValues: { reason: "" } });
  const mutation = useMutation({
    mutationFn: (reason: string | null) => runService[action](detail, reason),
    onSuccess: () => {
      notifications.show({ message: `Run “${detail.name}” ${done}` });
      modals.closeAll();
    },
    onError: (e) => notifications.show({ color: "red", message: `Couldn't ${verb} the run: ${e.message}` }),
  });

  return {
    form,
    onSubmit: form.onSubmit((v) => mutation.mutate(v.reason.trim() || null)),
    pending: mutation.isPending,
    title,
    placeholder,
    color,
  };
}
