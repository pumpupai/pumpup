import {
  Avatar,
  Badge,
  Box,
  Button,
  Center,
  Code,
  Collapse,
  Group,
  Input,
  Modal,
  PasswordInput,
  ScrollArea,
  SegmentedControl,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
  UnstyledButton,
} from "@mantine/core";
import type { UseFormReturnType } from "@mantine/form";
import { ArrowLeft, Plus, Search } from "lucide-react";
import type { ReactNode } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import classes from "./ConnectPickerModal.module.css";
import type {
  ConnectPickerArgs,
  ConnectPickerVM,
  HeaderValues,
  WorkspaceConnection,
  WorkspaceSection,
} from "./ConnectPickerViewModel";

const AUTH_OPTIONS = [
  { value: "oauth", label: "OAuth" },
  { value: "apiKey", label: "API key" },
  { value: "none", label: "No auth" },
];

type Props = ConnectPickerArgs & { opened: boolean };

/// The Add connection modal. Mantine mounts its body only while open, so the picker starts fresh each time.
export function ConnectPickerModal(p: Props) {
  const { opened, ...args } = p;
  return (
    <Modal onClose={p.onClose} opened={opened} size="lg" title="Add connection">
      <ConnectPickerBody {...args} />
    </Modal>
  );
}

type BodyProps = DependenciesOf<ApplicationGraph, "useConnectPickerViewModel"> & ConnectPickerArgs;

const ConnectPickerBody = injectComponent(InternalConnectPickerBody, ApplicationGraph);

/// The picker: the service list, or the form for a custom MCP server.
function InternalConnectPickerBody(p: BodyProps) {
  const vm = p.useConnectPickerViewModel(p);
  return vm.customOpen ? (
    <CustomServerForm vm={vm} />
  ) : (
    <ServiceList canAddNew={p.canAddNew} vm={vm} workspace={p.workspace} />
  );
}

/// One search over the workspace's connections and the directory, then the way to a custom server.
function ServiceList(p: { vm: ConnectPickerVM; canAddNew: boolean; workspace?: WorkspaceSection }) {
  const { vm, workspace } = p;
  return (
    <Stack gap="md">
      {vm.showSearch && (
        <TextInput
          data-autofocus
          leftSection={<Search size={16} />}
          onChange={(e) => vm.setSearch(e.currentTarget.value)}
          placeholder="Search services"
          value={vm.search}
        />
      )}
      {/* The search stays in view; both sections scroll as one list. */}
      <ScrollArea.Autosize mah="60vh" offsetScrollbars type="auto">
        <Stack gap="lg">
          {vm.showWorkspace && workspace && <WorkspaceRows rows={vm.workspaceRows} workspace={workspace} />}
          {vm.showDirectory && <DirectoryRows vm={vm} />}
          {vm.noMatches && (
            <Text c="dimmed" size="sm">
              No services match your search.
            </Text>
          )}
        </Stack>
      </ScrollArea.Autosize>
      {workspace?.hint && (
        <Text c="dimmed" size="sm">
          {workspace.hint}
        </Text>
      )}
      {p.canAddNew && (
        <Group justify="space-between">
          <Text c="dimmed" size="sm">
            Can't find your service?
          </Text>
          <Button onClick={vm.openCustom} size="xs" type="button" variant="default">
            Add custom MCP server
          </Button>
        </Group>
      )}
    </Stack>
  );
}

/// The workspace's live connections: one click adds one to the project, and those already on it are disabled.
function WorkspaceRows(p: { rows: WorkspaceConnection[]; workspace: WorkspaceSection }) {
  return (
    <Stack gap="xs">
      <Text fw={600} size="sm">
        In this workspace
      </Text>
      <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="xs">
        {p.rows.map((c) => (
          <ServiceRow
            action={
              c.added ? (
                <Badge color="gray" size="xs" variant="light">
                  Added
                </Badge>
              ) : (
                <AddIcon />
              )
            }
            connectedAgo={c.connectedAgo}
            connectedBy={c.connectedBy}
            disabled={c.added || p.workspace.busy}
            iconUrl={c.iconUrl}
            key={c.id}
            name={c.name}
            onClick={() => p.workspace.attach(c)}
          />
        ))}
      </SimpleGrid>
    </Stack>
  );
}

/// The provider directory; a row opens the provider's consent in a popup.
function DirectoryRows(p: { vm: ConnectPickerVM }) {
  const { vm } = p;
  return (
    <Stack gap="xs">
      <Text fw={600} size="sm">
        Connect a new service
      </Text>
      <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="xs">
        {vm.directoryRows.map((provider) => (
          <ServiceRow
            action={<AddIcon />}
            disabled={vm.busy}
            iconUrl={provider.iconUrl}
            key={provider.key}
            name={provider.name}
            onClick={() => vm.connect(provider)}
          />
        ))}
      </SimpleGrid>
    </Stack>
  );
}

/// One clickable service: logo, name, who connected it and when, and what a click does.
function ServiceRow(p: {
  name: string;
  iconUrl: string;
  action: ReactNode;
  disabled: boolean;
  onClick: () => void;
  connectedBy?: string;
  connectedAgo?: string;
}) {
  return (
    <UnstyledButton className={classes.row} disabled={p.disabled} onClick={p.onClick} type="button">
      <Group gap="sm" wrap="nowrap">
        <Avatar alt="" color="initials" name={p.name} radius="sm" size="sm" src={p.iconUrl} />
        <Box flex={1} miw={0}>
          <Text fw={500} size="sm" truncate>
            {p.name}
          </Text>
          {p.connectedBy && (
            <Text c="dimmed" size="xs" truncate>
              {p.connectedBy}
            </Text>
          )}
          {p.connectedAgo && (
            <Text c="dimmed" opacity={0.7} size="xs">
              {p.connectedAgo}
            </Text>
          )}
        </Box>
        {p.action}
      </Group>
    </UnstyledButton>
  );
}

function AddIcon() {
  return (
    <Center c="dimmed">
      <Plus size={14} />
    </Center>
  );
}

/// A custom MCP server URL with OAuth, an API key or no auth.
function CustomServerForm(p: { vm: ConnectPickerVM }) {
  const { vm } = p;
  const { customForm } = vm;
  return (
    <form noValidate onSubmit={vm.connectCustom}>
      <Stack gap="md">
        <Group>
          <Button
            leftSection={<ArrowLeft size={14} />}
            onClick={vm.closeCustom}
            size="compact-sm"
            type="button"
            variant="subtle"
          >
            Back
          </Button>
        </Group>
        <TextInput
          data-autofocus
          label="MCP server URL"
          placeholder="https://mcp.example.com/mcp"
          type="url"
          {...customForm.getInputProps("mcpUrl")}
        />
        <Input.Wrapper label="Authentication">
          <SegmentedControl data={AUTH_OPTIONS} fullWidth {...customForm.getInputProps("auth")} />
        </Input.Wrapper>
        <Collapse expanded={vm.apiKey}>
          <HeaderFields form={customForm} />
        </Collapse>
        <Group justify="flex-end">
          <Button loading={vm.busy} type="submit">
            Connect
          </Button>
        </Group>
      </Stack>
    </form>
  );
}

/// The header name and value, shared by the connect and reconnect forms.
export function HeaderFields<T extends HeaderValues>(p: { form: UseFormReturnType<T> }) {
  return (
    <Stack gap="xs" pt="sm">
      <TextInput label="Header name" withAsterisk {...p.form.getInputProps("headerName")} />
      <PasswordInput
        defaultVisible
        description={
          <>
            The full header value from the provider's docs, for example <Code>Bearer sk-123...</Code>.
          </>
        }
        label="Header value"
        placeholder="Bearer "
        withAsterisk
        {...p.form.getInputProps("headerValue")}
      />
    </Stack>
  );
}
