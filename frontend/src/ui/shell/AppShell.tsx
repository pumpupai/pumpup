import { Box, Divider, Group, AppShell as MantineAppShell, Stack, useMatches } from "@mantine/core";
import { useMediaQuery } from "@mantine/hooks";
import { platformUI } from "@platform/ui";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { INSTALLED_APP_QUERY } from "@/infra/install";
import { UpdateAvailableBanner } from "@/ui/common/components/UpdateAvailableBanner";
import { LiveToasts } from "@/ui/common/LiveToasts";
import { BillingBanner } from "@/ui/shell/BillingBanner";
import { MobileHeader } from "@/ui/shell/MobileHeader";
import { MobileNav } from "@/ui/shell/MobileNav";
import { NavbarSimple } from "@/ui/shell/NavbarSimple";
import { ProjectPane } from "@/ui/shell/ProjectPane";
import { PushBanner } from "@/ui/shell/PushBanner";
import classes from "./AppShell.module.css";

const { AppFeed } = platformUI;

/// The rail fits one project avatar across, with room at its left edge for the open project's dot.
const RAIL_WIDTH = 82;
/// The project pane, beside the rail on every project page.
const PANE_WIDTH = 280;

type AppShellProps = DependenciesOf<ApplicationGraph, "useAppShellViewModel"> & {
  children: React.ReactNode;
};

export const AppShell = injectComponent(InternalAppShell, ApplicationGraph);

/// On a desktop, anywhere: the project rail beside the flush page, and inside a project the project's pane beside the rail. On a
/// phone, anywhere: no rail; a top bar with the project switcher and workspace menu, and inside a project a bottom bar with
/// its pages. The notes feed wraps it all.
function InternalAppShell(p: AppShellProps) {
  const vm = p.useAppShellViewModel();
  const mobile = useMatches({ base: true, sm: false });
  // The installed app reaches the screen's bottom edge, under the home indicator: its bottom bar keeps at least `sm`
  // clear below the tabs (the device's own inset when larger); in the browser, at least `xs`.
  const standalone = useMediaQuery(INSTALLED_APP_QUERY);
  const bottomInset = standalone
    ? "max(env(safe-area-inset-bottom), var(--mantine-spacing-sm))"
    : "max(env(safe-area-inset-bottom), var(--mantine-spacing-xs))";

  return (
    <AppFeed projectId={vm.projectId}>
      <LiveToasts projectId={vm.projectId} />
      <MantineAppShell
        className={classes.root}
        footer={{ height: `calc(80px + ${bottomInset})`, collapsed: !mobile || !vm.projectId || vm.typing }}
        header={{ height: 48, collapsed: !mobile }}
        navbar={{
          width: vm.projectId ? RAIL_WIDTH + PANE_WIDTH : RAIL_WIDTH,
          breakpoint: "sm",
          collapsed: { mobile: true },
        }}
        padding={0}
        // The bars swap at once on a route change, rather than sliding in and out.
        transitionDuration={0}
      >
        {/* A collapsed header stays mounted off-screen — render it only where it shows. It stays opaque: iOS 26+
            installed PWAs blur the top edge unless a fixed opaque element touches it. */}
        {mobile && (
          <MantineAppShell.Header bg="var(--pu-page)" className={classes.chrome}>
            <MobileHeader />
          </MantineAppShell.Header>
        )}

        {!mobile && (
          <MantineAppShell.Navbar bg="transparent" className={classes.chrome} withBorder={!vm.onGround}>
            <Group align="stretch" gap={0} h="100%" wrap="nowrap">
              <Box flex={`0 0 ${RAIL_WIDTH}px`}>
                <NavbarSimple />
              </Box>
              {vm.projectId && <Divider orientation="vertical" />}
              {vm.projectId && (
                <Box flex={1} miw={0}>
                  <ProjectPane projectId={vm.projectId} />
                </Box>
              )}
            </Group>
          </MantineAppShell.Navbar>
        )}

        {mobile && vm.projectId && (
          // The mock's phone navigation: the project's main pages one tap away, the rest behind More.
          <MantineAppShell.Footer bg="var(--pu-page)" className={classes.chrome} pb={bottomInset}>
            <MobileNav projectId={vm.projectId} />
          </MantineAppShell.Footer>
        )}

        <MantineAppShell.Main h="100dvh">
          <Stack gap={0} h="100%">
            <UpdateAvailableBanner />
            <PushBanner />
            <BillingBanner />
            <Box bg={vm.onGround ? "transparent" : "var(--pu-page)"} className={classes.content} flex={1} mih={0}>
              {p.children}
            </Box>
          </Stack>
        </MantineAppShell.Main>
      </MantineAppShell>
    </AppFeed>
  );
}
