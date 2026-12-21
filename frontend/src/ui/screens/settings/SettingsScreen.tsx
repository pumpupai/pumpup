import {
  Box,
  Button,
  Divider,
  Flex,
  Group,
  type MantineColorScheme,
  NativeSelect,
  NavLink,
  Paper,
  SegmentedControl,
  Stack,
  Text,
  Title,
  useMantineColorScheme,
} from "@mantine/core";
import { platformUI } from "@platform/ui";
import { ExternalLink, Moon, Sun, SunMoon } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link, Redirect, Route, Switch } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { Page } from "@/ui/common/components/Page";
import { McpConnectionsScreen } from "./mcp/McpConnectionsScreen";
import { ProjectsAdminScreen } from "./projects/ProjectsAdminScreen";
import { SecretsScreen } from "./secrets/SecretsScreen";
import { SkillsScreen } from "./skills/SkillsScreen";

const SCHEME_OPTIONS: { label: ReactNode; value: MantineColorScheme }[] = [
  { label: <SchemeLabel icon={<Sun size={14} />} text="Light" />, value: "light" },
  { label: <SchemeLabel icon={<Moon size={14} />} text="Dark" />, value: "dark" },
  { label: <SchemeLabel icon={<SunMoon size={14} />} text="Auto" />, value: "auto" },
];

/// A theme option: its icon before its name.
function SchemeLabel(p: { icon: ReactNode; text: string }) {
  return (
    <Group gap={6} justify="center" wrap="nowrap">
      {p.icon}
      {p.text}
    </Group>
  );
}

const PreferencesSettings = injectComponent(InternalPreferencesSettings, ApplicationGraph);

/// The caller's own settings: the theme (Mantine's color scheme, kept in this browser), the hosted notification
/// preference center, opened in a new tab (the signed link never expires), and push on this device.
function InternalPreferencesSettings(p: DependenciesOf<ApplicationGraph, "usePreferencesViewModel">) {
  const vm = p.usePreferencesViewModel();
  const { colorScheme, setColorScheme } = useMantineColorScheme();
  return (
    <Paper radius="md" variant="surface">
      <PreferenceRow description="Choose the color theme on this device." title="Appearance">
        <SegmentedControl<MantineColorScheme> data={SCHEME_OPTIONS} onChange={setColorScheme} value={colorScheme} />
      </PreferenceRow>
      {vm.notificationsEnabled && (
        <>
          <Divider />
          <PreferenceRow description="Choose which emails Pump Up sends you." title="Notifications">
            <Button
              component="a"
              disabled={!vm.preferencesUrl}
              href={vm.preferencesUrl}
              rightSection={<ExternalLink size={14} />}
              target="_blank"
              variant="default"
            >
              Notification preferences
            </Button>
          </PreferenceRow>
          <Divider />
          <PreferenceRow description={vm.push.description} title="Push on this device">
            {vm.push.button && (
              <Button
                disabled={vm.push.button.disabled}
                loading={vm.push.button.loading}
                onClick={vm.push.button.onClick}
                variant="default"
              >
                {vm.push.button.label}
              </Button>
            )}
          </PreferenceRow>
        </>
      )}
    </Paper>
  );
}

/// One setting: its title and description, its control on the right (wrapping below on a narrow pane).
function PreferenceRow(p: { title: string; description: string; children: ReactNode }) {
  return (
    <Group gap="md" justify="space-between" p="md">
      <Stack gap="xxs" miw={200}>
        <Text fw={500}>{p.title}</Text>
        <Text c="dimmed" size="sm">
          {p.description}
        </Text>
      </Stack>
      {p.children}
    </Group>
  );
}

/// The pane mounted under each section's `base` — core panes plus cloud-adapter panes when built for cloud.
const PANES: Record<string, ReactNode> = {
  "/preferences": <PreferencesSettings />,
  "/projects": <ProjectsAdminScreen />,
  "/mcp": <McpConnectionsScreen />,
  "/skills": <SkillsScreen />,
  "/secrets": <SecretsScreen />,
  ...platformUI.cloudSettingsPanes,
};

export const SettingsScreen = injectComponent(InternalSettingsScreen, ApplicationGraph);

/// Nested settings page — a flat section rail beside the active auth-provider surface (it path-routes its
/// own sub-tabs, navbar hidden). The `<Switch>` picks the pane; bare/unknown lands on Profile.
function InternalSettingsScreen(p: DependenciesOf<ApplicationGraph, "useSettingsViewModel">) {
  const vm = p.useSettingsViewModel();
  return (
    <Page title="Settings">
      {/* Under `sm` the rail is a select above the pane. */}
      <NativeSelect
        aria-label="Settings section"
        data={vm.options}
        hiddenFrom="sm"
        onChange={(e) => vm.onSelectSection(e.currentTarget.value)}
        value={vm.location}
      />
      <Flex align="flex-start" gap="xl">
        {/* The rail beside the pane, each as tall as its own content; a NavLink's own sm inset lines its labels up
            with the title's. */}
        <Box flex="0 0 auto" mx="-sm" visibleFrom="sm" w={240}>
          {vm.sections.map((section, i) => (
            <Box key={section.base}>
              {section.showHeading && (
                <Text c="dimmed" fw={600} mb="xxs" mt={i === 0 ? 0 : "md"} px="sm" size="xs" tt="uppercase">
                  {section.heading}
                </Text>
              )}
              {section.links.map((link) => (
                <NavLink active={link.active} component={Link} href={link.href} key={link.href} label={link.label} />
              ))}
            </Box>
          ))}
          {vm.billingPortalUrl && (
            <Box>
              <Text c="dimmed" fw={600} mb="xxs" mt="md" px="sm" size="xs" tt="uppercase">
                Billing
              </Text>
              <NavLink
                component="a"
                href={vm.billingPortalUrl}
                label="Manage billing"
                rel="noopener noreferrer"
                rightSection={<ExternalLink size={14} />}
                target="_blank"
              />
            </Box>
          )}
        </Box>
        <Box flex={1} miw={0}>
          {vm.title && (
            <Title mb="md" order={3}>
              {vm.title}
            </Title>
          )}
          <Switch>
            {vm.sections.map((section) => (
              <Route key={section.base} nest path={section.base}>
                {PANES[section.base]}
              </Route>
            ))}
            <Route>
              <Redirect to={vm.defaultPath} />
            </Route>
          </Switch>
        </Box>
      </Flex>
    </Page>
  );
}
