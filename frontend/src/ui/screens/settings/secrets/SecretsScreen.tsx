import {
  Alert,
  Box,
  Button,
  Code,
  Flex,
  Group,
  Modal,
  Paper,
  PasswordInput,
  Skeleton,
  Stack,
  Text,
  TextInput,
} from "@mantine/core";
import { Plus } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { SecretCard, SecretsVM } from "./SecretsViewModel";

export const SecretsScreen = injectComponent(InternalSecretsScreen, ApplicationGraph);

/// The Secrets pane — the org's secret names and, for admins, add, rotate and delete.
function InternalSecretsScreen(p: DependenciesOf<ApplicationGraph, "useSecretsViewModel">) {
  const vm = p.useSecretsViewModel();
  return (
    <Stack gap="md">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Text c="dimmed" size="sm">
          Secrets are available to scripts the agent runs, as environment variables. Use scoped, low-privilege keys. A
          value cannot be read back after you save it.
        </Text>
        {vm.isAdmin ? (
          <Button flex="0 0 auto" leftSection={<Plus size={16} />} onClick={vm.openAdd}>
            Add secret
          </Button>
        ) : (
          <Text c="dimmed" size="sm">
            Ask an organization admin to add secrets.
          </Text>
        )}
      </Flex>
      {vm.error && <Alert color="red">{vm.error}</Alert>}
      {vm.loading && <Skeleton h={72} />}
      {vm.empty && (
        <Paper p="lg" variant="surface">
          <Text c="dimmed" size="sm" ta="center">
            No secrets yet.
          </Text>
        </Paper>
      )}
      {vm.cards.map((card) => (
        <SecretRowView card={card} key={card.id} vm={vm} />
      ))}
      <SecretModal vm={vm} />
    </Stack>
  );
}

/// One secret: its env var name, who set it and when, and the admin's actions.
function SecretRowView(p: { card: SecretCard; vm: SecretsVM }) {
  const { card, vm } = p;
  return (
    <Paper p="md" variant="surface">
      <Flex
        align={{ base: "flex-start", sm: "center" }}
        direction={{ base: "column", sm: "row" }}
        gap="sm"
        justify="space-between"
      >
        <Box>
          <Code>${card.name}</Code>
          <Text c="dimmed" size="sm">
            {card.byline}
          </Text>
        </Box>
        {vm.isAdmin && (
          <Group gap="xs" wrap="nowrap">
            <Button disabled={vm.busy} onClick={() => vm.openRotate(card)} size="xs" variant="default">
              Rotate
            </Button>
            <Button color="red" disabled={vm.busy} onClick={() => vm.remove(card)} size="xs" variant="subtle">
              Delete
            </Button>
          </Group>
        )}
      </Flex>
    </Paper>
  );
}

/// The add and rotate dialog: one form, the name fixed on rotate.
function SecretModal(p: { vm: SecretsVM }) {
  const { dialog, form } = p.vm;
  return (
    <Modal onClose={dialog.close} opened={dialog.opened} title={dialog.title}>
      <form noValidate onSubmit={p.vm.save}>
        <Stack gap="md">
          <TextInput
            data-autofocus={dialog.rotating ? undefined : true}
            description="The environment variable scripts read, for example STRIPE_KEY."
            disabled={dialog.rotating}
            label="Name"
            placeholder="STRIPE_KEY"
            withAsterisk
            {...form.getInputProps("name")}
          />
          <PasswordInput
            data-autofocus={dialog.rotating ? true : undefined}
            description="Stored encrypted. You cannot read it back."
            label="Value"
            withAsterisk
            {...form.getInputProps("value")}
          />
          <Group justify="flex-end">
            <Button onClick={dialog.close} variant="default">
              Cancel
            </Button>
            <Button loading={p.vm.busy} type="submit">
              {dialog.submitLabel}
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
