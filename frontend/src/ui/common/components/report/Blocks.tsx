import { Accordion, Badge, Group, Image, Paper, SimpleGrid, Stack, Tabs, Text, Title } from "@mantine/core";
import { MarkdownDocument } from "@/ui/common/components/MarkdownDocument";
import { ChartBlock } from "./ChartBlock";
import { DatasetTable } from "./DatasetTable";
import type { Media, Metric, Report, Select } from "./reportTypes";
import { BlockError, type FileLookup } from "./WithDataset";

export type ReportBlock = Report["blocks"][number];
type BlockProps<B> = { block: B; file: FileLookup };

/// A metric's change badge colour, by its intent.
const INTENT_COLOR: Record<NonNullable<Metric["intent"]>, string> = {
  positive: "green",
  negative: "red",
  neutral: "gray",
};

/// A list of blocks, one under another.
export function Blocks(p: { blocks: ReportBlock[]; file: FileLookup }) {
  return (
    <Stack gap="lg">
      {p.blocks.map((b) => (
        <Titled block={b} file={p.file} key={b.id} />
      ))}
    </Stack>
  );
}

/// A block with its title as a heading above it; a toggle or select uses its title itself.
function Titled(p: BlockProps<ReportBlock>) {
  const heading = p.block.type !== "toggle" && p.block.type !== "select" && p.block.title;
  return (
    <Stack gap="xs">
      {heading && <Title order={5}>{heading}</Title>}
      <Block block={p.block} file={p.file} />
    </Stack>
  );
}

/// One block, by its type.
function Block(p: BlockProps<ReportBlock>) {
  const b = p.block;
  switch (b.type) {
    case "markdown":
      return <MarkdownDocument>{b.text}</MarkdownDocument>;
    case "metric":
      return <MetricBlock block={b} />;
    case "group":
      return (
        <SimpleGrid cols={{ base: 1, sm: b.columns ?? 1 }}>
          {b.blocks.map((c) => (
            <Titled block={c} file={p.file} key={c.id} />
          ))}
        </SimpleGrid>
      );
    case "toggle":
      return (
        <Accordion variant="contained">
          <Accordion.Item value={b.id}>
            <Accordion.Control>{b.title ?? "Details"}</Accordion.Control>
            <Accordion.Panel>
              <Blocks blocks={b.blocks} file={p.file} />
            </Accordion.Panel>
          </Accordion.Item>
        </Accordion>
      );
    case "select":
      return <SelectBlock block={b} file={p.file} />;
    case "media":
      return <MediaBlock block={b} file={p.file} />;
    case "chart":
      return <ChartBlock block={b} file={p.file} />;
    case "datatable":
      return <DatasetTable block={b} file={p.file} />;
  }
}

/// A labelled value, with its change as a badge coloured by intent.
function MetricBlock(p: { block: Metric }) {
  const { label, value, change, intent } = p.block;
  return (
    <Paper p="md">
      <Text c="dimmed" size="sm">
        {label}
      </Text>
      <Group align="baseline" gap="xs">
        <Text fw={600} fz={28}>
          {value}
        </Text>
        {change && (
          <Badge color={INTENT_COLOR[intent ?? "neutral"]} variant="light">
            {change}
          </Badge>
        )}
      </Group>
    </Paper>
  );
}

/// One tab per child, labelled by the child's title.
function SelectBlock(p: BlockProps<Select>) {
  const children = p.block.blocks;
  return (
    <Tabs defaultValue={children[0]?.id} keepMounted={false}>
      <Tabs.List>
        {children.map((c, i) => (
          <Tabs.Tab key={c.id} value={c.id}>
            {c.title ?? `Tab ${i + 1}`}
          </Tabs.Tab>
        ))}
      </Tabs.List>
      {children.map((c) => (
        <Tabs.Panel key={c.id} pt="md" value={c.id}>
          <Block block={c} file={p.file} />
        </Tabs.Panel>
      ))}
    </Tabs>
  );
}

/// An image from the report's files.
function MediaBlock(p: BlockProps<Media>) {
  const upload = p.file(p.block.src);
  if (!upload) {
    return <BlockError>Unknown file "{p.block.src}"</BlockError>;
  }
  return <Image alt={p.block.alt ?? ""} radius="md" src={upload.url} />;
}
