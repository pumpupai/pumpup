import {
  ActionIcon,
  Anchor,
  Box,
  Button,
  Code,
  Collapse,
  Fieldset,
  Group,
  Input,
  PasswordInput,
  SegmentedControl,
  Stack,
  Switch,
  Text,
  TextInput,
  Tooltip,
} from "@mantine/core";
import { BookOpen, CircleHelp, Clock, Webhook } from "lucide-react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import type { AgentDetail, Encoding } from "@/rpc/types";
import { CopyField } from "@/ui/common/components/CopyField";
import { TriggerCard } from "@/ui/common/components/TriggerCard";
import type { AgentTriggersVM, WebhookMode } from "./AgentTriggersViewModel";

const MODE_OPTIONS: { value: WebhookMode; label: string }[] = [
  { value: "ApiKey", label: "API key" },
  { value: "Open", label: "No key" },
  { value: "Hmac", label: "HMAC" },
  { value: "StandardWebhooks", label: "Standard Webhooks" },
];

const ENCODING_OPTIONS: { value: Encoding; label: string }[] = [
  { value: "HEX", label: "Hex" },
  { value: "BASE64", label: "Base64" },
];

type Props = DependenciesOf<ApplicationGraph, "useAgentTriggersViewModel"> & { detail: AgentDetail };

export const AgentTriggers = injectComponent(InternalAgentTriggers, ApplicationGraph);

/// The webhook card alone, with the agent it starts under its title — for the project's Triggers page.
export const AgentWebhook = injectComponent(InternalAgentWebhook, ApplicationGraph);

/// The Settings page's Triggers section — how runs start without a person: on a schedule, or from
/// a webhook.
function InternalAgentTriggers(p: Props) {
  const vm = p.useAgentTriggersViewModel(p.detail);
  return (
    <Stack gap="sm">
      <ScheduleCard vm={vm} />
      <WebhookCard vm={vm} />
    </Stack>
  );
}

function InternalAgentWebhook(p: Props) {
  const vm = p.useAgentTriggersViewModel(p.detail);
  return <WebhookCard note={`Starts ${p.detail.name}`} vm={vm} />;
}

/// The schedule card, read-only — the summary (cadence, zone, next run or Paused, input text and data), or a
/// pointer to the agent when there is none. The agent sets and changes it.
function ScheduleCard(p: { vm: AgentTriggersVM }) {
  const { vm } = p;
  return (
    <TriggerCard
      icon={Clock}
      note="Start a run of this agent on a recurring schedule."
      right={
        <Tooltip label="Schedules fire on a 5-minute tick — anything finer collapses onto it." withArrow>
          <Text c="dimmed" component="span" lh={1}>
            <CircleHelp size={15} />
          </Text>
        </Tooltip>
      }
      title="Schedule"
    >
      {vm.card ? (
        <Stack gap="sm">
          <Box>
            <Text fw={500} size="sm">
              {vm.card.summary}{" "}
              <Text c="dimmed" component="span" size="sm">
                · {vm.card.zone}
              </Text>
            </Text>
            <Text c="dimmed" size="sm">
              {vm.card.nextRun}
            </Text>
          </Box>
          {vm.card.text && (
            <Box>
              <Text c="dimmed" size="xs">
                Input text
              </Text>
              <Text size="sm">{vm.card.text}</Text>
            </Box>
          )}
          {vm.card.data && (
            <Box>
              <Text c="dimmed" size="xs">
                Input data
              </Text>
              <Code block>{vm.card.data}</Code>
            </Box>
          )}
        </Stack>
      ) : (
        <Text c="dimmed" size="sm">
          No schedule. Ask your assistant to add one.
        </Text>
      )}
    </TriggerCard>
  );
}

/// The webhook card — its docs link and on/off switch; while on, its URL (copyable) and how a call authenticates.
/// The owner changes both; members see them read-only.
function WebhookCard(p: { vm: AgentTriggersVM; note?: string }) {
  const { vm } = p;
  const { form } = vm;
  return (
    <TriggerCard
      icon={Webhook}
      note={p.note}
      right={
        <Group gap="xs" wrap="nowrap">
          <Tooltip label="Docs" withArrow>
            <ActionIcon
              aria-label="Webhook docs"
              color="gray"
              component="a"
              href="https://docs.pumpup.com/reference/webhooks"
              rel="noreferrer"
              target="_blank"
              variant="subtle"
            >
              <BookOpen size={16} strokeWidth={1.5} />
            </ActionIcon>
          </Tooltip>
          <Switch
            checked={vm.enabled}
            disabled={!vm.isOwner || vm.toggling}
            label="On"
            labelPosition="left"
            onChange={(e) => vm.toggleEnabled(e.currentTarget.checked)}
            size="sm"
          />
        </Group>
      }
      title="Webhook"
    >
      {vm.webhookUrl ? (
        <form noValidate onSubmit={vm.onSubmit}>
          <Stack gap="sm">
            <CopyField label="webhook URL" value={vm.webhookUrl} />
            <Fieldset disabled={!vm.isOwner} m={0} p={0} variant="unstyled">
              <Stack gap="sm">
                <Input.Wrapper label="Authentication">
                  <SegmentedControl data={MODE_OPTIONS} fullWidth {...form.getInputProps("mode")} />
                </Input.Wrapper>
                <Text c="dimmed" size="sm">
                  {vm.modeHint}{" "}
                  {vm.showStandardLink && (
                    <Anchor href="https://www.standardwebhooks.com/" rel="noreferrer" size="sm" target="_blank">
                      About Standard Webhooks
                    </Anchor>
                  )}
                </Text>
                <Collapse expanded={vm.showHmac}>
                  <Stack gap="sm">
                    <TextInput
                      description={
                        <>
                          From the sender's docs, e.g. <Code>X-Hub-Signature-256</Code>.
                        </>
                      }
                      label="Signature header"
                      placeholder="X-Signature"
                      withAsterisk
                      {...form.getInputProps("header")}
                    />
                    <Input.Wrapper label="Encoding">
                      <SegmentedControl data={ENCODING_OPTIONS} fullWidth {...form.getInputProps("encoding")} />
                    </Input.Wrapper>
                    <TextInput
                      description={
                        <>
                          Optional, e.g. <Code>sha256=</Code>.
                        </>
                      }
                      label="Prefix"
                      {...form.getInputProps("prefix")}
                    />
                  </Stack>
                </Collapse>
                <Collapse expanded={vm.showSecret}>
                  <PasswordInput
                    description="Re-enter it on each save."
                    label="Signing secret"
                    withAsterisk
                    {...form.getInputProps("secret")}
                  />
                </Collapse>
                <Collapse expanded={vm.showEventIdHeader}>
                  <TextInput
                    description={
                      <>
                        Optional, e.g. <Code>X-GitHub-Delivery</Code>. A repeated id doesn't start a second run.
                      </>
                    }
                    label="Event id header"
                    {...form.getInputProps("eventIdHeader")}
                  />
                </Collapse>
              </Stack>
            </Fieldset>
            {vm.isOwner && (
              <Group justify="flex-end">
                <Button disabled={!vm.dirty} loading={vm.saving} size="sm" type="submit" variant="default">
                  Save
                </Button>
              </Group>
            )}
          </Stack>
        </form>
      ) : (
        <Text c="dimmed" size="sm">
          Off. Turn it on to get a URL.
        </Text>
      )}
    </TriggerCard>
  );
}
