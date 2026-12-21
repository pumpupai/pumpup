import type { ReactNode } from "react";
import type { ProjectDetail } from "@/rpc/types";

/// Pass-through feed wrapper on OSS.
/// TODO(phase-2): Subscribe to real-time agent notes over `live.watch`.
export function AppFeed(p: { projectId: string | null; children: ReactNode }) {
  return <>{p.children}</>;
}

/// SlackKit project channel picker is cloud-only (Phase 2 uses webhook URLs in `pumpup.yaml`).
export function ProjectSlackSection(_p: { project: ProjectDetail }) {
  return null;
}
