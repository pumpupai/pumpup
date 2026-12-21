import { Button, Group, Indicator, NavLink, Paper, Stack, Text, Transition } from "@mantine/core";
import { useClickOutside, useDisclosure, useHotkeys } from "@mantine/hooks";
import { Ellipsis } from "lucide-react";
import { type ReactNode, useState } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import classes from "./MobileNav.module.css";
import type { NavItem } from "./ProjectPaneViewModel";
import { NAV_ICONS, phoneIndicator } from "./projectNavDisplay";

/// A tab's ink, and the current tab's tint — `color-mix` makes it from the primary itself, so it holds in both schemes
/// (Mantine's `light` variant goes near-black in dark mode).
const TAB_INK = "light-dark(var(--mantine-color-gray-7), var(--mantine-color-dark-1))";
const ACTIVE_TINT = "color-mix(in srgb, var(--mantine-primary-color-filled) 10%, transparent)";

export const MobileNav = injectComponent(InternalMobileNav, ApplicationGraph);

/// The phone's bottom bar inside a project: the main pages as tabs, the rest in More's sheet.
function InternalMobileNav(p: DependenciesOf<ApplicationGraph, "useProjectPaneViewModel"> & { projectId: string }) {
  const vm = p.useProjectPaneViewModel(p.projectId);
  const [moreOpened, more] = useDisclosure(false);
  const [moreButton, setMoreButton] = useState<HTMLButtonElement | null>(null);
  const [sheet, setSheet] = useState<HTMLDivElement | null>(null);
  useClickOutside(more.close, null, [moreButton, sheet]);
  useHotkeys([["Escape", more.close]]);
  return (
    <>
      {/* Only the tabs and More inside the Group — `grow` sizes each child by the number of children. */}
      <Group component="nav" gap="xxs" grow h="100%" px="xs" wrap="nowrap">
        {vm.phoneTabs.map((item) => (
          <PhoneTab item={item} key={item.href} />
        ))}
        <Button
          {...tabLook(vm.moreActive || moreOpened)}
          aria-expanded={moreOpened}
          onClick={more.toggle}
          ref={setMoreButton}
        >
          <TabFace icon={<Ellipsis size={22} strokeWidth={1.75} />} label="More" />
        </Button>
      </Group>
      <Transition duration={180} mounted={moreOpened} timingFunction="ease-out" transition="slide-up">
        {(styles) => (
          <Paper
            bottom="100%"
            className={classes.sheet}
            left={0}
            pos="absolute"
            pt="md"
            px="xs"
            ref={setSheet}
            right={0}
            // Transition hands its frame's styles as a style object; Mantine has no prop for them.
            style={styles}
          >
            <Text c="dimmed" fw={600} px="sm" size="xs" truncate tt="uppercase">
              {vm.projectName}
            </Text>
            <Stack gap={0} pb="xs" pt="xs">
              {vm.phoneMore.map((item) => (
                <MoreLink item={item} key={item.href} onPick={more.close} />
              ))}
            </Stack>
          </Paper>
        )}
      </Transition>
    </>
  );
}

/// One bottom-bar tab, with the Inbox's count or the Assistant's dot on its icon.
function PhoneTab(p: { item: NavItem }) {
  const { item } = p;
  const Icon = NAV_ICONS[item.kind];
  const indicator = phoneIndicator(item.badge);
  return (
    <Button {...tabLook(item.active)} component={Link} href={item.href}>
      <TabFace
        icon={
          <Indicator
            disabled={!indicator.shown}
            display="flex"
            label={indicator.label}
            offset={2}
            size={indicator.size}
          >
            <Icon size={22} strokeWidth={1.75} />
          </Indicator>
        }
        label={item.label}
      />
    </Button>
  );
}

/// A tab as a Mantine Button (which presses in on tap): quiet ink, or the current one in the primary colour on a faint
/// tint of it.
function tabLook(active: boolean) {
  return {
    bg: active ? ACTIVE_TINT : undefined,
    c: active ? "var(--mantine-primary-color-filled)" : TAB_INK,
    classNames: { root: classes.tab, inner: classes.tab, label: classes.tab },
    fw: active ? 600 : 400,
    h: "auto",
    miw: 0,
    px: 0,
    radius: "md",
    variant: "transparent",
  } as const;
}

/// A tab's face: icon over label, padded to a 60px touch target.
function TabFace(p: { icon: ReactNode; label: string }) {
  return (
    <Stack align="center" gap={4} justify="center" mih={60}>
      {p.icon}
      <Text fw="inherit" fz="xs" lh="xs" maw="100%" truncate>
        {p.label}
      </Text>
    </Stack>
  );
}

/// One page in the More sheet; picking it closes the sheet.
function MoreLink(p: { item: NavItem; onPick: () => void }) {
  const { item } = p;
  const Icon = NAV_ICONS[item.kind];
  return (
    <NavLink
      active={item.active}
      component={Link}
      href={item.href}
      label={item.label}
      leftSection={<Icon size={20} strokeWidth={1.5} />}
      mih={48}
      onClick={p.onPick}
    />
  );
}
