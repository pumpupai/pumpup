import { ActionIcon, Avatar, Box, Button, Group, Image, Menu, Text, Tooltip } from "@mantine/core";
import {
  ChevronDown,
  Circle,
  CircleHelp,
  Download,
  LogOut,
  MessageSquare,
  ScrollText,
  Settings,
  Users,
} from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import logo from "@/assets/logo.png";
import { FEEDBACK_URL, HELP_URL } from "@/common/links";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { APP_VERSION, BUILD_NUMBER, GIT_SHA } from "@/infra/buildVersion";
import { routes } from "@/routes";
import classes from "./WorkspaceMenu.module.css";

/// The workspace menu behind the logo, at the top of the desktop's project rail; it opens beside the rail.
export function WorkspaceMenu() {
  return (
    <Menu position="right-start" shadow="md" width={260}>
      <Menu.Target>
        <Button aria-label="Workspace menu" color="gray" px="xs" size="compact-md" variant="subtle">
          <Group gap="xxs" wrap="nowrap">
            <Image alt="Pump Up" className={classes.logo} h={20} src={logo} w="auto" />
            <ChevronDown size={16} strokeWidth={1.5} />
          </Group>
        </Button>
      </Menu.Target>
      <Menu.Dropdown>
        <WorkspaceMenuItems />
      </Menu.Dropdown>
    </Menu>
  );
}

export const PhoneWorkspaceMenu = injectComponent(InternalPhoneWorkspaceMenu, ApplicationGraph);

/// The workspace menu on a phone, behind the user's avatar in the top bar — with installing Pump Up, as a phone has no
/// sidebar.
function InternalPhoneWorkspaceMenu(p: DependenciesOf<ApplicationGraph, "useWorkspaceMenuViewModel">) {
  const { me } = p.useWorkspaceMenuViewModel();
  return (
    <Menu position="bottom-end" shadow="md" width={260}>
      <Menu.Target>
        <ActionIcon aria-label="Workspace menu" color="gray" radius="xl" size="lg" variant="subtle">
          <Avatar color="blue" radius="xl" size="sm" src={me?.imageUrl}>
            {me?.initial}
          </Avatar>
        </ActionIcon>
      </Menu.Target>
      <Menu.Dropdown>
        <WorkspaceMenuItems phone />
      </Menu.Dropdown>
    </Menu>
  );
}

export const WorkspaceMenuItems = injectComponent(InternalWorkspaceMenuItems, ApplicationGraph);

/// The workspace menu's contents — the signed-in user, settings, logs, members, installing Pump Up (phone),
/// help, feedback, log out, and the build and live status.
function InternalWorkspaceMenuItems(
  p: DependenciesOf<ApplicationGraph, "useWorkspaceMenuViewModel"> & { phone?: boolean },
) {
  const vm = p.useWorkspaceMenuViewModel();
  const { me } = vm;
  /// `me` is null only briefly during the auth provider's load cycle; initAuth() blocks React
  /// mount until it is loaded + signed in, so in practice this is always populated.
  if (!me) {
    return null;
  }
  return (
    <>
      <Group gap="sm" p="xs" wrap="nowrap">
        <Avatar color="blue" radius="xl" size="md" src={me.imageUrl}>
          {me.initial}
        </Avatar>
        <Box miw={0}>
          <Text fw={500} size="sm" truncate>
            {me.displayName}
          </Text>
          <Text c="dimmed" size="xs" truncate>
            {me.email}
          </Text>
        </Box>
      </Group>
      <Menu.Divider />
      <Menu.Item component={Link} href={routes.settings()} leftSection={<Settings size={16} strokeWidth={1.5} />}>
        Workspace settings
      </Menu.Item>
      <Menu.Item component={Link} href={routes.logs()} leftSection={<ScrollText size={16} strokeWidth={1.5} />}>
        Logs
      </Menu.Item>
      {vm.orgMembersHref && (
        <Menu.Item component={Link} href={vm.orgMembersHref} leftSection={<Users size={16} strokeWidth={1.5} />}>
          Invite and manage members
        </Menu.Item>
      )}
      <Menu.Divider />
      {p.phone && vm.install && (
        <Menu.Item leftSection={<Download size={16} strokeWidth={1.5} />} onClick={vm.install}>
          Install Pump Up
        </Menu.Item>
      )}
      <Menu.Item
        component="a"
        href={HELP_URL}
        leftSection={<CircleHelp size={16} strokeWidth={1.5} />}
        rel="noopener noreferrer"
        target="_blank"
      >
        Help
      </Menu.Item>
      <Menu.Item
        component="a"
        href={FEEDBACK_URL}
        leftSection={<MessageSquare size={16} strokeWidth={1.5} />}
        rel="noopener noreferrer"
        target="_blank"
      >
        Feedback
      </Menu.Item>
      <Menu.Item color="red" leftSection={<LogOut size={16} strokeWidth={1.5} />} onClick={vm.signOut}>
        Log out
      </Menu.Item>
      <Menu.Divider />
      <Group justify="space-between" px="sm" py="xxs" wrap="nowrap">
        <Tooltip label={`build ${BUILD_NUMBER} · ${GIT_SHA}`} position="right" withArrow>
          <Text c="dimmed" size="xs">
            v{APP_VERSION}
          </Text>
        </Tooltip>
        <Group c="dimmed" gap="xxs" wrap="nowrap">
          <Box c={vm.live.color} lh={0}>
            <Circle fill="currentColor" size={8} strokeWidth={0} />
          </Box>
          <Text size="xs">{vm.live.label}</Text>
        </Group>
      </Group>
    </>
  );
}
