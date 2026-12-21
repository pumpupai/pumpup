import { modals } from "@mantine/modals";
import { notifications } from "@mantine/notifications";
import { useMutation } from "@tanstack/react-query";
import * as R from "remeda";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useResolvedUploads } from "@/hooks/uploads";
import { useIsProjectOwner } from "@/hooks/useIsProjectOwner";
import type { ObjectId } from "@/rpc/runtime";
import type { AgentDetail, ProjectDetail } from "@/rpc/types";
import type { AgentService } from "@/services/AgentService";
import type { ProjectService } from "@/services/ProjectService";
import { type MetadataRow, metadataRows } from "./metadataDisplay";

/// What the Data section shows the context of — a project (shared by its agents) or one agent.
export type DataOwner = { kind: "project"; value: ProjectDetail } | { kind: "agent"; value: AgentDetail };

/// One context-file row — the owner's claim (label) joined with its resolved signed URL (null
/// while the URL is still minting; `unavailable` once the resolve has failed).
export type ContextFile = {
  uploadId: ObjectId;
  label: string;
  url: string | null;
  size: number | null;
  unavailable: boolean;
};

/// The helper texts per owner kind; `noun` is what the remove dialog calls the owner.
const COPY: Record<DataOwner["kind"], { noun: string; filesHelp: string; metadataHelp: string }> = {
  project: {
    noun: "project",
    filesHelp: "Reference documents for every agent in this project.",
    metadataHelp: "Static data every agent in this project can access. Set by the Assistant.",
  },
  agent: {
    noun: "agent",
    filesHelp: "Reference documents the agent reads alongside the instructions. The project's files are also included.",
    metadataHelp:
      "Data the agent can use when it runs. Set by the Assistant. The project's metadata is also included; values set here have priority over the same project metadata values.",
  },
};

/// The Data section — the owner's context files (upload/attach, download, detach) and a read-only
/// view of its operator-set metadata bag and, for a project, its scratch pad. Takes the Settings page's loaded project
/// or agent.
export function useContextDataViewModel(
  rpc: Rpc,
  agentService: AgentService,
  projectService: ProjectService,
  owner: DataOwner,
) {
  const { id, files: attached } = owner.value;
  // the two services take the same inputs; a mounted section never changes its owner kind
  const api = owner.kind === "project" ? projectService : agentService;
  const copy = COPY[owner.kind];
  const isOwner = useIsProjectOwner(rpc, owner.kind === "project" ? owner.value.id : owner.value.projectId);

  /// Upload then claim in one flow — the file lands attached or not at all (a failed attach leaves
  /// the upload orphaned, and the sweep deletes it after a day).
  const attach = useMutation({
    mutationFn: (file: File) => api.attachFile(id, file),
    onSuccess: () => notifications.show({ message: "File attached" }),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });
  const detach = useMutation({
    mutationFn: (uploadId: ObjectId) => api.detachFile(id, uploadId),
    onSuccess: () => notifications.show({ message: "File removed" }),
    onError: (e) => notifications.show({ color: "red", message: e.message }),
  });

  const { resolved, failed } = useResolvedUploads(attached.map((f) => f.uploadId));
  const resolvedById = R.indexBy(resolved, (u) => u.id);
  const files: ContextFile[] = attached.map((f) => ({
    uploadId: f.uploadId,
    label: f.label,
    url: resolvedById[f.uploadId]?.url ?? null,
    size: resolvedById[f.uploadId]?.size ?? null,
    unavailable: failed.includes(f.uploadId),
  }));

  const confirmDetach = (file: ContextFile) =>
    modals.openConfirmModal({
      title: "Remove file",
      children: `Remove “${file.label}” from this ${copy.noun}? The stored file is deleted after a day unless re-attached.`,
      labels: { confirm: "Remove", cancel: "Cancel" },
      confirmProps: { color: "red" },
      onConfirm: () => detach.mutate(file.uploadId),
    });

  const metadata: MetadataRow[] = metadataRows(owner.value.metadata);
  // null for an agent: only a project has a scratch pad
  const scratchPad: MetadataRow[] | null = owner.kind === "project" ? metadataRows(owner.value.scratchPad) : null;

  return {
    isOwner,
    files,
    filesHelp: copy.filesHelp,
    uploading: attach.isPending,
    upload: (file: File) => attach.mutate(file),
    confirmDetach,
    metadata,
    metadataHelp: copy.metadataHelp,
    scratchPad,
  };
}

export type ContextDataVM = ReturnType<typeof useContextDataViewModel>;
