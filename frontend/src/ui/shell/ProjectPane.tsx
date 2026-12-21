import { ActionIcon, Badge, Box, Group, Menu, NavLink, ScrollArea, Stack, Text, ThemeIcon } from "@mantine/core";
import { Settings, Wrench } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ProjectIcon } from "@/ui/common/components/ProjectIcon";
import { Dot } from "@/ui/screens/agents/Dot";
import classes from "./ProjectPane.module.css";
import type { NavBadge, NavItem, PaneRun } from "./ProjectPaneViewModel";
import { NAV_ICONS } from "./projectNavDisplay";

type Props = DependenciesOf<ApplicationGraph, "useProjectPaneViewModel"> & { projectId: string };

export const ProjectPane = injectComponent(InternalProjectPane, ApplicationGraph);

/// The desktop's project pane, beside the rail, on every project page: the project and its pulse, its pages, then what it is working on.
function InternalProjectPane(p: Props) {
  const vm = p.useProjectPaneViewModel(p.projectId);
  return (
    <Stack gap="sm" h="100%" p="sm">
      <Box pt="xs" px="sm">
        <Group gap="xs" wrap="nowrap">
          {/* The project's icon and name together, as the project's logo. */}
          <Group flex={1} gap="xs" miw={0} wrap="nowrap">
            {/* After Notion's page icons: the icon on Mantine's light tile, in the project's colour. */}
            <ThemeIcon color={vm.projectTileColour} flex="0 0 auto" radius="sm" size="md" variant="light">
              <ProjectIcon icon={vm.projectIcon} size={16} />
            </ThemeIcon>
            <Text fw={600} miw={0} title={vm.projectName} truncate>
              {vm.projectName}
            </Text>
          </Group>
          <Menu position="bottom-end" withinPortal>
            <Menu.Target>
              <ActionIcon aria-label="Project settings" color="gray" variant="subtle">
                <Settings size={18} strokeWidth={1.5} />
              </ActionIcon>
            </Menu.Target>
            <Menu.Dropdown>
              {vm.gear.map((item) => (
                <GearItem item={item} key={item.href} />
              ))}
            </Menu.Dropdown>
          </Menu>
        </Group>
        <Text c="dimmed" pt="xxs" size="xs">
          {vm.pulse}
        </Text>
      </Box>
      <ScrollArea flex={1} mih={0}>
        <Stack gap="xxs">
          {vm.links.map((item) => (
            <PaneLink colour={vm.projectColour} item={item} key={item.href} />
          ))}
        </Stack>
        {vm.failed && (
          <>
            <SectionLabel>Suggested fixes</SectionLabel>
            {vm.fixFailed ? (
              <NavLink
                color="gray"
                component="button"
                description="Fix with Assistant"
                label={
                  <Text inherit size="xs">
                    {vm.failed}
                  </Text>
                }
                leftSection={<Wrench size={16} strokeWidth={1.5} />}
                onClick={vm.fixFailed}
                py="xxs"
              />
            ) : (
              <Text c="dimmed" px="sm" size="xs">
                {vm.failed}
              </Text>
            )}
          </>
        )}
        <SectionLabel>Working on</SectionLabel>
        {vm.workingOn.length === 0 ? (
          <Text c="dimmed" px="sm" size="xs">
            Nothing running
          </Text>
        ) : (
          <Stack gap="xxs">
            {vm.workingOn.map((run) => (
              <RunLink key={run.id} run={run} />
            ))}
            {vm.workingOnMore && (
              <Text c="dimmed" px="sm" size="xs">
                {vm.workingOnMore}
              </Text>
            )}
          </Stack>
        )}
      </ScrollArea>
    </Stack>
  );
}

/// A section's heading in the pane.
function SectionLabel(p: { children: ReactNode }) {
  return (
    <Text c="dimmed" fw={600} mt="md" px="sm" py="xxs" size="xs" tt="uppercase">
      {p.children}
    </Text>
  );
}

/// One running run: a blinking green dot, its name, and when it started under it, in small text.
function RunLink(p: { run: PaneRun }) {
  const { run } = p;
  return (
    <NavLink
      color="gray"
      component={Link}
      description={run.when}
      href={run.href}
      label={
        <Text inherit size="xs" truncate>
          {run.name}
        </Text>
      }
      leftSection={
        <Box className={classes.blink}>
          <Dot color="sage" />
        </Box>
      }
      py="xxs"
    />
  );
}

/// One project page, with its count badge when there is one, its dot, or its total as plain text; the open page's in the
/// project's own colour, on the card white (`--pu-nav-active`, lightTheme.css).
function PaneLink(p: { item: NavItem; colour: string }) {
  const { item } = p;
  const Icon = NAV_ICONS[item.kind];
  return (
    <NavLink
      __vars={{ "--pu-nav-active": "var(--pu-card)" }}
      active={item.active}
      color={p.colour}
      component={Link}
      href={item.href}
      label={item.label}
      leftSection={<Icon size={18} strokeWidth={1.5} />}
      rightSection={<PaneBadge badge={item.badge} />}
    />
  );
}

/// A link's count, dot or total.
function PaneBadge(p: { badge: NavBadge }) {
  switch (p.badge?.type) {
    case "count":
      return (
        <Badge size="sm" variant="filled">
          {p.badge.n}
        </Badge>
      );
    case "dot":
      return <Dot color="blue" />;
    case "total":
      // The count badge's shape in quiet grey: a total, not a call to act.
      return (
        <Badge color="gray" size="sm" variant="light">
          {p.badge.n}
        </Badge>
      );
    case undefined:
      return null;
  }
}

/// One page behind the gear, with its icon.
function GearItem(p: { item: NavItem }) {
  const { item } = p;
  const Icon = NAV_ICONS[item.kind];
  return (
    <Menu.Item component={Link} href={item.href} leftSection={<Icon size={16} strokeWidth={1.5} />}>
      {item.label}
    </Menu.Item>
  );
}
