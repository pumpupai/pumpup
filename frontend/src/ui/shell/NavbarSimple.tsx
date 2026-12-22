import { ActionIcon, Box, Divider, Indicator, Menu, ScrollArea, Stack, Tooltip } from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { CircleHelp, Download, Settings, Trash2 } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { HELP_URL } from "@/common/links";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import { NewProjectAvatar, ProjectAvatar } from "@/ui/common/components/ProjectAvatar";
import { WorkspaceMenu } from "@/ui/shell/WorkspaceMenu";
import classes from "./NavbarSimple.module.css";
import type { RailProject } from "./NavbarViewModel";

/// The rail's icons are drawn thin, all but the open project's.
const RAIL_STROKE = 1.25;
/// A project's slot in the rail: a little bigger than the avatar inside it.
const RAIL_SLOT = 68;
/// The project's avatar in its slot.
const RAIL_AVATAR = 66;
/// How far in from the slot's corner the waiting badge sits: on the avatar's top-right corner, which is inset in the slot.
const RAIL_BADGE_INSET = 12;
/// The dot beside the open project, as beside an open app in the macOS Dock on the left of the screen.
const OPEN_DOT = 4;
/// From the slot's left edge to the dot's: at the rail's own edge (the rail is 82 wide, the slot 68, centred), well
/// clear of the avatar.
const DOT_LEFT = -6;

export const NavbarSimple = injectComponent(InternalNavbarSimple, ApplicationGraph);

/// The desktop's project rail: the workspace menu, building a new project, every project as its icon, then the resources at the
/// foot. Each icon names itself in a tooltip.
function InternalNavbarSimple(p: DependenciesOf<ApplicationGraph, "useNavbarViewModel">) {
  const vm = p.useNavbarViewModel();
  return (
    <Stack align="center" component="nav" gap="xs" h="100%" py="sm">
      <WorkspaceMenu />
      <Divider w="60%" />
      {/* Above the projects: an empty key for a new one, so it never reads as a project. */}
      <NewProjectButton active={vm.newProjectActive} />
      {/* Full width, so a button's badge past its corner isn't clipped by the scroll viewport. No gap between the projects:
          each slot already leaves room round its avatar. */}
      <ScrollArea flex={1} mih={0} scrollbars="y" type="never" w="100%">
        <Stack align="center" gap={0} py="xxs">
          {vm.railProjects.map((project) => (
            <RailProjectButton key={project.id} project={project} />
          ))}
        </Stack>
      </ScrollArea>
      <Divider w="60%" />
      {vm.install && (
        <Tooltip label="Install Pump Up" position="right" withArrow>
          <ActionIcon
            aria-label="Install Pump Up"
            c="dimmed"
            color="gray"
            onClick={vm.install}
            size="xl"
            variant="subtle"
          >
            <Download size={20} strokeWidth={RAIL_STROKE} />
          </ActionIcon>
        </Tooltip>
      )}
      {/* Help center, which links on to the feature requests board. */}
      <Tooltip label="Help & Request Features" position="right" withArrow>
        <ActionIcon
          aria-label="Help & Request Features"
          c="dimmed"
          color="gray"
          component="a"
          href={HELP_URL}
          rel="noopener noreferrer"
          size="xl"
          target="_blank"
          variant="subtle"
        >
          <CircleHelp size={20} strokeWidth={RAIL_STROKE} />
        </ActionIcon>
      </Tooltip>
    </Stack>
  );
}

/// One project as its button, held pressed while open, with its waiting count as a badge or the unread chat's dot; dragged up or down to reorder the rail; a right click opens its menu (Settings, Delete) for an owner.
function RailProjectButton(p: { project: RailProject }) {
  const { project } = p;
  const [menuOpen, menu] = useDisclosure(false);
  return (
    <Box pos="relative">
      {/* The open project's marker: a dot at the rail's left edge, level with its avatar. */}
      {project.active && (
        <Box
          bdrs="xl"
          bg="var(--mantine-color-text)"
          h={OPEN_DOT}
          left={DOT_LEFT}
          pos="absolute"
          top={(RAIL_SLOT - OPEN_DOT) / 2}
          w={OPEN_DOT}
        />
      )}
      {/* Red, as the macOS Dock's badges. */}
      <Indicator
        className={classes.slot}
        classNames={{ indicator: classes.badge }}
        color="red"
        disabled={project.waiting === 0 && !project.unread}
        fw={700}
        label={project.waiting || undefined}
        mod={{ pressed: project.active }}
        offset={RAIL_BADGE_INSET}
        size={project.waiting ? 18 : 9}
      >
        <Menu onClose={menu.close} opened={menuOpen} position="right-start">
          <Menu.Target>
            <Tooltip disabled={project.railDragging} label={project.name} position="right" withArrow>
              <ActionIcon
                aria-label={project.name}
                color="gray"
                component={Link}
                draggable
                href={project.href}
                onContextMenu={(e) => openMenu(e, project.canManage, menu.open)}
                onDragEnd={project.onDragEnd}
                onDragEnter={project.onDragEnter}
                // Allows the drop, so the drag ends here without the browser's fly-back.
                onDragOver={(e) => e.preventDefault()}
                onDragStart={project.onDragStart}
                opacity={project.dragging ? 0.4 : undefined}
                radius="lg"
                size={RAIL_SLOT}
                // The avatar is its own button: no box round it; the open project shows by the dot beside it and its press.
                variant="transparent"
              >
                <ProjectAvatar
                  icon={project.icon}
                  name={project.name}
                  projectId={project.id}
                  selected={project.active}
                  size={RAIL_AVATAR}
                />
              </ActionIcon>
            </Tooltip>
          </Menu.Target>
          <Menu.Dropdown>
            <Menu.Item component={Link} href={project.settingsHref} leftSection={<Settings size={14} />}>
              Settings
            </Menu.Item>
            <Menu.Item
              disabled={project.deleting}
              // Only the bin is red; the confirm dialog carries the warning.
              leftSection={
                <Box c="red" component="span" display="flex">
                  <Trash2 size={14} />
                </Box>
              }
              onClick={project.onDelete}
            >
              Delete project
            </Menu.Item>
          </Menu.Dropdown>
        </Menu>
      </Indicator>
    </Box>
  );
}

/// Opens the project's own menu in place of the browser's; for a project the user can't manage, the browser's shows.
function openMenu(e: React.MouseEvent, canManage: boolean, open: () => void) {
  if (canManage) {
    e.preventDefault();
    open();
  }
}

/// "Build new project" as an empty key in the rail, the same size and shape as the projects' buttons below it, so it fits in
/// with them but never reads as one.
function NewProjectButton(p: { active: boolean }) {
  return (
    <Tooltip label="Build new project" position="right" withArrow>
      <ActionIcon
        aria-label="Build new project"
        // Darker than the dimmed project icons in both schemes, so the plus reads clearly inside its dashed outline.
        c="light-dark(var(--mantine-color-gray-7), var(--mantine-color-dark-1))"
        color="gray"
        component={Link}
        href={routes.newProject}
        size={RAIL_SLOT}
        variant="transparent"
      >
        <NewProjectAvatar active={p.active} size={RAIL_AVATAR} />
      </ActionIcon>
    </Tooltip>
  );
}
