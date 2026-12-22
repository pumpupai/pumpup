import { useState } from "react";
import { useObserver } from "react-obsidian";
import * as R from "remeda";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useInstall } from "@/hooks/useInstall";
import { isProjectOwner } from "@/hooks/useIsProjectOwner";
import { useProjectOrder } from "@/hooks/useProjectOrder";
import { useUrlProjectId } from "@/hooks/useUrlProjectId";
import { useWaitingRuns } from "@/hooks/useWaitingRuns";
import type { ChatTurns } from "@/models/ChatTurns";
import { routes } from "@/routes";
import type { ProjectService } from "@/services/ProjectService";
import { useDeleteProject } from "@/ui/screens/projects/useDeleteProject";

/// One project in the desktop rail: its icon, lit while the URL is in it, with its waiting count as a badge or, with none
/// waiting, a dot once a chat reply lands while its chat is closed.
export type RailProject = {
  id: string;
  name: string;
  icon: string;
  href: string;
  /// Its settings page, the menu's first item.
  settingsHref: string;
  active: boolean;
  waiting: number;
  unread: boolean;
  /// Being dragged to a new place in the rail.
  dragging: boolean;
  /// Any project is being dragged: the tooltips stay shut, as the drag swallows the pointer leaving them.
  railDragging: boolean;
  onDragStart: () => void;
  /// Dragged over: the dragged project moves into this one's place.
  onDragEnter: () => void;
  onDragEnd: () => void;
  /// The user owns it, so a right click opens its menu (Settings, Delete); otherwise the browser's own shows.
  canManage: boolean;
  /// A project delete is in flight: disables the rail's Delete menu item until it settles.
  deleting: boolean;
  /// Asks, then deletes the project.
  onDelete: () => void;
};

/// The desktop's project rail and the phone's project switcher: every project, with its waiting runs and unread chat, in the order
/// this browser keeps them (dragged in the rail). The project's own pages are the pane's (`ProjectPaneViewModel`). The phone
/// switcher shares this view model and leaves its drag and menu parts unused.
export function useNavbarViewModel(rpc: Rpc, assistantChat: ChatTurns, projectService: ProjectService) {
  const [location] = useLocation();
  const projectId = useUrlProjectId();
  const projectsQuery = rpc.projects.list.useQuery({});
  const waitingRuns = useWaitingRuns(rpc);
  const install = useInstall();
  const [unreadChats] = useObserver(assistantChat.unread);
  const [order, setOrder] = useProjectOrder();
  /// The project being dragged in the rail; null when none.
  const [draggingId, setDraggingId] = useState<string | null>(null);
  const { confirmDelete, deleting } = useDeleteProject(projectService);

  // Projects the order does not name yet (new ones) go last; a stable sort keeps them in the list's order.
  const projects = R.sortBy(projectsQuery.data?.items ?? [], (project) => {
    const place = order.indexOf(project.id);
    return place === -1 ? Number.POSITIVE_INFINITY : place;
  });
  const waitingByProject = R.countBy(waitingRuns, (r) => r.projectId);

  const railProjects = projects.map(
    (project): RailProject => ({
      id: project.id,
      name: project.name,
      icon: project.icon,
      href: routes.project(project.id),
      settingsHref: routes.projectSettings(project.id),
      active: project.id === projectId,
      waiting: waitingByProject[project.id] ?? 0,
      unread: unreadChats.has(project.id),
      dragging: project.id === draggingId,
      railDragging: draggingId !== null,
      onDragStart: () => setDraggingId(project.id),
      onDragEnter: () => moveDragged(project.id),
      onDragEnd: () => setDraggingId(null),
      canManage: isProjectOwner(project),
      deleting,
      onDelete: () => confirmDelete(project),
    }),
  );

  const openProject = railProjects.find((project) => project.active);

  /// Puts the dragged project in `targetId`'s place, so the rail reorders as the pointer moves.
  function moveDragged(targetId: string) {
    if (draggingId === null || draggingId === targetId) {
      return;
    }
    const ids = projects.map((project) => project.id).filter((id) => id !== draggingId);
    const target = projects.findIndex((project) => project.id === targetId);
    setOrder([...ids.slice(0, target), draggingId, ...ids.slice(target)]);
  }

  return {
    /// Installing Pump Up as an app, at the rail's foot; null inside the installed app itself.
    install,
    /// The new-project page is open, so "Build new project" is lit.
    newProjectActive: location === routes.newProject,
    /// The rail's projects, in this browser's order.
    railProjects,
    /// The phone switcher's button: the open project's icon and name; the default glyph and "Projects" on workspace pages.
    projectIcon: openProject?.icon ?? "",
    projectLabel: openProject?.name ?? "Projects",
  };
}

export type NavbarVM = ReturnType<typeof useNavbarViewModel>;
