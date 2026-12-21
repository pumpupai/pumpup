import { ActionIcon, Anchor, Box, Button, Card, Code, FileButton, Stack, Table, Text } from "@mantine/core";
import { Trash2, Upload } from "lucide-react";
import { useRef } from "react";
import { type DependenciesOf, injectComponent } from "react-obsidian";
import { fileSize } from "@/common/utils";
import { ApplicationGraph } from "@/graphs/ApplicationGraph";
import { ACCEPT } from "@/hooks/uploads";
import type { ContextDataVM, DataOwner } from "./ContextDataViewModel";
import { MetadataValue } from "./MetadataValue";
import type { MetadataRow } from "./metadataDisplay";

type Props = DependenciesOf<ApplicationGraph, "useContextDataViewModel"> & { owner: DataOwner };

export const ContextData = injectComponent(InternalContextData, ApplicationGraph);

/// A Settings page's Data section — the project's or agent's context files, the operator-set metadata bag and the
/// project's scratch pad.
function InternalContextData(p: Props) {
  const vm = p.useContextDataViewModel(p.owner);
  return (
    <Stack gap="sm">
      <FilesCard vm={vm} />
      <MetadataCard vm={vm} />
      {vm.scratchPad && <ScratchPadCard rows={vm.scratchPad} />}
    </Stack>
  );
}

/// The context-files card — the attached files as download links and, for the owner, per-row remove
/// and the upload control.
function FilesCard(p: { vm: ContextDataVM }) {
  const { vm } = p;
  // Reset the native input after each pick so the same file can be re-uploaded (see FieldInput).
  const resetFile = useRef<() => void>(null);
  return (
    <Card padding="lg" variant="surface">
      <Stack gap="sm">
        <Box>
          <Text fw={600}>Context files</Text>
          <Text c="dimmed" size="sm">
            {vm.filesHelp}
          </Text>
        </Box>
        {vm.files.length > 0 ? (
          <Table verticalSpacing="xs">
            <Table.Tbody>
              {vm.files.map((f) => (
                <Table.Tr key={f.uploadId}>
                  <Table.Td>
                    {f.url ? (
                      <Anchor href={f.url} size="sm" target="_blank">
                        {f.label}
                      </Anchor>
                    ) : (
                      <Text size="sm">{f.unavailable ? `${f.label} (unavailable)` : f.label}</Text>
                    )}
                  </Table.Td>
                  <Table.Td w={100}>
                    <Text c="dimmed" size="sm">
                      {f.size !== null ? fileSize.format(f.size) : ""}
                    </Text>
                  </Table.Td>
                  {vm.isOwner && (
                    <Table.Td w={48}>
                      <ActionIcon
                        aria-label={`Remove ${f.label}`}
                        color="red"
                        onClick={() => vm.confirmDetach(f)}
                        variant="subtle"
                      >
                        <Trash2 size={16} />
                      </ActionIcon>
                    </Table.Td>
                  )}
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        ) : (
          <Text c="dimmed" size="sm">
            No files yet.
          </Text>
        )}
        {vm.isOwner && (
          <FileButton
            accept={ACCEPT}
            onChange={(f) => {
              if (f) {
                vm.upload(f);
              }
              resetFile.current?.();
            }}
            resetRef={resetFile}
          >
            {(props) => (
              <Button
                {...props}
                leftSection={<Upload size={16} />}
                loading={vm.uploading}
                variant="default"
                w="fit-content"
              >
                Upload file
              </Button>
            )}
          </FileButton>
        )}
      </Stack>
    </Card>
  );
}

/// The metadata card — a read-only key/value view of the owner's bag; it's written by the Assistant
/// and the agents, not here.
function MetadataCard(p: { vm: ContextDataVM }) {
  const { vm } = p;
  return (
    <Card padding="lg" variant="surface">
      <Stack gap="sm">
        <Box>
          <Text fw={600}>Metadata</Text>
          <Text c="dimmed" size="sm">
            {vm.metadataHelp}
          </Text>
        </Box>
        <BagRows empty="No metadata yet." rows={vm.metadata} />
      </Stack>
    </Card>
  );
}

/// The scratch pad card — a read-only key/value view of the state the project's agents write as they run.
function ScratchPadCard(p: { rows: MetadataRow[] }) {
  return (
    <Card padding="lg" variant="surface">
      <Stack gap="sm">
        <Box>
          <Text fw={600}>Scratch pad</Text>
          <Text c="dimmed" size="sm">
            Shared state the agents of this project write as they run. A project owner can clear a key from the
            Assistant.
          </Text>
        </Box>
        <BagRows empty="Nothing yet." rows={p.rows} />
      </Stack>
    </Card>
  );
}

/// A bag's key/value rows as a table, nested values set in code; `empty` when there are none.
function BagRows(p: { rows: MetadataRow[]; empty: string }) {
  return p.rows.length > 0 ? (
    <Table verticalSpacing="xs">
      <Table.Tbody>
        {p.rows.map((row) => (
          <Table.Tr key={row.key}>
            <Table.Td w="30%">
              <Text fw={500} size="sm">
                {row.key}
              </Text>
            </Table.Td>
            <Table.Td>
              {row.value.json ? (
                <Code>{row.value.text}</Code>
              ) : (
                <Text size="sm">
                  <MetadataValue value={row.value} />
                </Text>
              )}
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  ) : (
    <Text c="dimmed" size="sm">
      {p.empty}
    </Text>
  );
}
