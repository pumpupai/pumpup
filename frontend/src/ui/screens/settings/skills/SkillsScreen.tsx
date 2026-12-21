import {
  Alert,
  Anchor,
  Box,
  Button,
  Flex,
  Group,
  Modal,
  Paper,
  Skeleton,
  Stack,
  Switch,
  Tabs,
  Text,
  TextInput,
} from "@mantine/core";
import { FolderGit2, Plus } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ProjectIcon } from "@/ui/common/components/ProjectIcon";
import type { CustomSkillRow, SkillRow, SkillsVM } from "./SkillsViewModel";

const CUSTOM_TAB = "custom";

export const SkillsScreen = injectComponent(InternalSkillsScreen, ApplicationGraph);

/// The Skills pane — a tab per team of the curated library, each skill with its on/off switch, after a Custom tab.
function InternalSkillsScreen(p: DependenciesOf<ApplicationGraph, "useSkillsViewModel">) {
  const vm = p.useSkillsViewModel();
  return (
    <Stack gap="md">
      <Text c="dimmed" size="sm">
        Reference material the Assistant loads when it builds your projects and agents.
      </Text>
      {vm.error && <Alert color="red">{vm.error}</Alert>}
      {vm.loading && <Skeleton h={72} />}
      <Tabs defaultValue={CUSTOM_TAB}>
        <Tabs.List>
          <Tabs.Tab leftSection={<FolderGit2 size={16} />} value={CUSTOM_TAB}>
            Custom
          </Tabs.Tab>
          {vm.groups.map((group) => (
            <Tabs.Tab key={group.team} leftSection={<ProjectIcon icon={group.icon} size={16} />} value={group.team}>
              {group.team}
            </Tabs.Tab>
          ))}
        </Tabs.List>
        <Tabs.Panel pt="md" value={CUSTOM_TAB}>
          <CustomTab vm={vm} />
        </Tabs.Panel>
        {vm.groups.map((group) => (
          <Tabs.Panel key={group.team} pt="md" value={group.team}>
            <Stack gap="xs">
              {group.rows.map((row) => (
                <SkillRowView key={row.key} row={row} vm={vm} />
              ))}
            </Stack>
          </Tabs.Panel>
        ))}
      </Tabs>
      <AddSkillModal vm={vm} />
    </Stack>
  );
}

/// The Custom tab: the admin's Add button, then the org's custom skills.
function CustomTab(p: { vm: SkillsVM }) {
  const { vm } = p;
  return (
    <Stack gap="xs">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Text c="dimmed" size="sm">
          Skills your organization adds from its own GitHub repositories.
        </Text>
        {vm.isAdmin ? (
          <Button leftSection={<Plus size={16} />} onClick={vm.addDialog.open}>
            Add custom skill
          </Button>
        ) : (
          <Text c="dimmed" size="sm">
            Ask an organization admin to change skills.
          </Text>
        )}
      </Flex>
      {vm.customEmpty && (
        <Paper p="lg" variant="surface">
          <Text c="dimmed" size="sm" ta="center">
            No custom skills yet.
          </Text>
        </Paper>
      )}
      {vm.custom.map((row) => (
        <CustomSkillView key={row.key} row={row} vm={vm} />
      ))}
    </Stack>
  );
}

/// One custom skill: its key, the GitHub folder it comes from, and the admin's Remove.
function CustomSkillView(p: { row: CustomSkillRow; vm: SkillsVM }) {
  const { row, vm } = p;
  return (
    <Paper p="md" variant="surface">
      <Group gap="sm" justify="space-between" wrap="nowrap">
        <Box miw={0}>
          <Text fw={600}>{row.key}</Text>
          <Anchor href={row.href} rel="noopener" size="sm" target="_blank">
            {row.source}
          </Anchor>
        </Box>
        {vm.isAdmin && (
          <Button color="red" disabled={vm.removing} onClick={() => vm.remove(row)} size="xs" variant="subtle">
            Remove
          </Button>
        )}
      </Group>
    </Paper>
  );
}

/// One curated skill: name, author and summary, and its switch (read-only for non-admins).
function SkillRowView(p: { row: SkillRow; vm: SkillsVM }) {
  const { row, vm } = p;
  return (
    <Paper p="md" variant="surface">
      <Group gap="sm" justify="space-between" wrap="nowrap">
        <Box miw={0}>
          <Text fw={600}>{row.name}</Text>
          <Text c="dimmed" size="xs">
            {row.author}
          </Text>
          <Text c="dimmed" size="sm">
            {row.summary}
          </Text>
        </Box>
        <Switch
          aria-label={row.name}
          checked={row.enabled}
          disabled={!vm.isAdmin || row.pending}
          onChange={(e) => vm.toggle(row, e.currentTarget.checked)}
        />
      </Group>
    </Paper>
  );
}

/// The add dialog: a GitHub repository URL and the skill's name; a decline shows above the buttons.
function AddSkillModal(p: { vm: SkillsVM }) {
  const { addDialog } = p.vm;
  return (
    <Modal onClose={addDialog.close} opened={addDialog.opened} title="Add custom skill">
      <form noValidate onSubmit={addDialog.save}>
        <Stack gap="md">
          <TextInput
            data-autofocus
            label="Repository URL"
            placeholder="https://github.com/owner/repo"
            withAsterisk
            {...addDialog.form.getInputProps("url")}
          />
          <TextInput
            description="The skill's folder name, or the name in its SKILL.md."
            label="Skill name"
            placeholder="invoice-check"
            withAsterisk
            {...addDialog.form.getInputProps("name")}
          />
          {addDialog.error && <Alert color="red">{addDialog.error}</Alert>}
          <Group justify="flex-end">
            <Button onClick={addDialog.close} variant="default">
              Cancel
            </Button>
            <Button loading={addDialog.busy} type="submit">
              Add
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
