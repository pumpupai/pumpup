import { notifications } from "@mantine/notifications";
import { useEffect } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { useLocation } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { toastNudge } from "@/infra";
import type { ProjectRow, Toast, ToastKind } from "@/rpc/types";
import classes from "./LiveToasts.module.css";

/// The toast's prefix per kind of toast nudge.
const LIVE_PREFIX: Record<ToastKind, string> = { INPUT: "Input", EXCEPTION: "Exception" };

type Props = DependenciesOf<ApplicationGraph, "useLiveToastsViewModel"> & { projectId: string | null };

export const LiveToasts = injectComponent(InternalLiveToasts, ApplicationGraph);

/// Toasts each request and exception from the nudge stream that `isShown` lets through.
function InternalLiveToasts(p: Props) {
  const [, navigate] = useLocation();
  const { projects } = p.useLiveToastsViewModel();

  useEffect(() => {
    return toastNudge.subscribe((t) => {
      if (t && isShown(t, p.projectId, projects)) {
        showToast(`${LIVE_PREFIX[t.kind]}: ${t.title}`, t.path, navigate);
      }
    });
  }, [p.projectId, projects, navigate]);

  return null;
}

/// An org-wide toast always; inside a project only its own; elsewhere only a project the user is a member of.
function isShown(t: Toast, projectId: string | null, projects: ProjectRow[] | undefined) {
  const allowed = projectId ? [projectId] : (projects ?? []).map((a) => a.id);
  return t.projectId === null || allowed.includes(t.projectId);
}

/// One toast of one line; a click goes to `path` and dismisses the toast.
export function showToast(message: string, path: string, navigate: (path: string) => void) {
  const id = notifications.show({
    autoClose: 8_000,
    // One line — Mantine's message, its title left out.
    message,
    className: classes.toastLink,
    onClick: () => {
      notifications.hide(id);
      navigate(path);
    },
  });
}
