import { Badge, Button, Group, Menu, Text } from "@mantine/core";
import { Check, ChevronDown, Plus } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { Link } from "wouter";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { routes } from "@/routes";
import { PHONE_ACTIONS_ID } from "@/ui/common/components/PageHeader";
import { ProjectIcon } from "@/ui/common/components/ProjectIcon";
import { Dot } from "@/ui/screens/agents/Dot";
import { PhoneWorkspaceMenu } from "@/ui/shell/WorkspaceMenu";

export const MobileHeader = injectComponent(InternalMobileHeader, ApplicationGraph);

/// The phone's top bar — which project you are in (tap to switch), the page's own controls, the notifications, and the
/// workspace menu.
function InternalMobileHeader(p: DependenciesOf<ApplicationGraph, "useNavbarViewModel">) {
  const vm = p.useNavbarViewModel();
  return (
    <Group h="100%" justify="space-between" pl="xxs" pr="sm" wrap="nowrap">
      <Menu position="bottom-start" shadow="md" width={260}>
        <Menu.Target>
          <Button
            color="gray"
            leftSection={<ProjectIcon icon={vm.projectIcon} />}
            miw={0}
            px="xs"
            rightSection={<ChevronDown size={16} strokeWidth={1.5} />}
            variant="subtle"
          >
            <Text fw={500} truncate>
              {vm.projectLabel}
            </Text>
          </Button>
        </Menu.Target>
        <Menu.Dropdown>
          {vm.railProjects.map((project) => (
            <Menu.Item
              component={Link}
              href={project.href}
              key={project.id}
              leftSection={<ProjectIcon icon={project.icon} />}
              rightSection={
                // As on the rail: the project's waiting count in red, else its unread chat's dot; then a tick on the open project.
                <Group gap="xs" wrap="nowrap">
                  {project.waiting > 0 ? (
                    <Badge color="red" size="sm">
                      {project.waiting}
                    </Badge>
                  ) : (
                    project.unread && <Dot color="red" />
                  )}
                  {project.active && <Check size={16} strokeWidth={1.5} />}
                </Group>
              }
            >
              {project.name}
            </Menu.Item>
          ))}
          <Menu.Divider />
          <Menu.Item
            c="dimmed"
            component={Link}
            href={routes.newProject}
            leftSection={<Plus size={16} strokeWidth={1.5} />}
          >
            Build new project
          </Menu.Item>
        </Menu.Dropdown>
      </Menu>
      <Group gap="xs" wrap="nowrap">
        <Group gap="xs" id={PHONE_ACTIONS_ID} wrap="nowrap" />
        <PhoneWorkspaceMenu />
      </Group>
    </Group>
  );
}
