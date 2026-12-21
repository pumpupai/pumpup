import { Badge, Box, Card, Center, Group, Image, Modal, ScrollArea, Stack, Text, UnstyledButton } from "@mantine/core";
import { useDisclosure } from "@mantine/hooks";
import { ChartColumn, FileText, ImageOff } from "lucide-react";
import { type ReactNode, useState } from "react";
import { fileSize } from "@/common/utils";
import type { ResolvedUpload } from "@/hooks/uploads";
import { ReportModal } from "@/ui/common/components/report/ReportModal";
import { isMarkdown, isReport } from "@/ui/common/components/report/reportDisplay";
import classes from "./Attachments.module.css";

/// A run file ready to render as a card — the resolved upload joined with its run-level label.
export type ResolvedAttachment = ResolvedUpload & { label: string };

type Props = { attachments: ResolvedAttachment[] };

const CARD_W = 168;
const PREVIEW_H = 96;
/// The gallery's thumbnail edge.
const THUMB = 56;
/// The large image's frame height: full width, but a preview (full size is a click away), not a page-tall photo.
const MAIN_H = 320;
/// The grey behind a file card's icon and a failed image's placeholder.
const PLACEHOLDER_BG = "light-dark(var(--mantine-color-gray-light), var(--mantine-color-dark-6))";

/// Whether an attachment shows as a picture rather than a file card.
export function isImage(a: ResolvedAttachment): boolean {
  return a.contentType.startsWith("image/");
}

/// A listing-style gallery, as eBay's: the chosen image large on top in a full-width frame of fixed height, every
/// image as a thumbnail strip under it (none for a single image). A thumbnail picks the large image; the large image
/// opens full size. Empty → nothing.
export function ImageGallery(p: Props) {
  const [chosenId, setChosenId] = useState<string | null>(null);
  const [opened, { open, close }] = useDisclosure(false);
  const main = p.attachments.find((a) => a.id === chosenId) ?? p.attachments[0];
  if (!main) {
    return null;
  }
  return (
    <Stack gap="xs">
      <UnstyledButton aria-label={`View ${main.label}`} onClick={open}>
        <Box bdrs="md" bg="var(--pu-ground)" className={classes.zoom} h={MAIN_H}>
          <SafeImage attachment={main} fit="contain" h="100%" key={main.id} radius="sm" />
        </Box>
      </UnstyledButton>
      {p.attachments.length > 1 && (
        <ScrollArea scrollbars="x" type="never">
          <Group gap="xs" wrap="nowrap">
            {p.attachments.map((a) => (
              <UnstyledButton
                aria-label={`Show ${a.label}`}
                aria-pressed={a.id === main.id}
                bd={a.id === main.id ? "2px solid var(--mantine-color-text)" : "1px solid var(--pu-card-border)"}
                bdrs="sm"
                flex="0 0 auto"
                h={THUMB}
                key={a.id}
                onClick={() => setChosenId(a.id)}
                w={THUMB}
              >
                <SafeImage attachment={a} fit="cover" h="100%" radius="sm" />
              </UnstyledButton>
            ))}
          </Group>
        </ScrollArea>
      )}
      <Lightbox attachment={main} onClose={close} opened={opened} />
    </Stack>
  );
}

/// Email-style attachment cards at the foot of the agent's message — uniform fixed-size cards in
/// one wrapped row; images open a Modal lightbox, reports and Markdown the report modal, other files a new tab.
/// Empty → nothing.
export function Attachments(p: Props) {
  const [opened, { open, close }] = useDisclosure(false);
  const [selected, setSelected] = useState<ResolvedAttachment | null>(null);
  const [report, setReport] = useState<ResolvedAttachment | null>(null);
  if (p.attachments.length === 0) {
    return null;
  }
  const show = (a: ResolvedAttachment) => {
    setSelected(a);
    open();
  };
  return (
    <Group gap="sm">
      {p.attachments.map((a) => (
        <AttachmentButton attachment={a} key={a.id} onImage={show} onReport={setReport} />
      ))}
      {selected && <Lightbox attachment={selected} onClose={close} opened={opened} />}
      <ReportModal onClose={() => setReport(null)} title={report?.label ?? ""} uploadId={report?.id ?? null} />
    </Group>
  );
}

/// One card by file kind: an image, a report or Markdown opens in place, anything else in a new tab.
function AttachmentButton(p: {
  attachment: ResolvedAttachment;
  onImage: (a: ResolvedAttachment) => void;
  onReport: (a: ResolvedAttachment) => void;
}) {
  const a = p.attachment;
  if (isImage(a)) {
    return (
      <UnstyledButton aria-label={`View ${a.label}`} onClick={() => p.onImage(a)}>
        <AttachmentCard attachment={a} preview={<SafeImage attachment={a} fit="cover" h={PREVIEW_H} />} />
      </UnstyledButton>
    );
  }
  if (isReport(a)) {
    return (
      <UnstyledButton aria-label={`View ${a.label}`} onClick={() => p.onReport(a)}>
        <AttachmentCard
          attachment={a}
          caption="Report"
          label={a.label.replace(/\.json$/, "")}
          preview={<IconPreview badge="Report" icon={<ChartColumn size={28} />} />}
        />
      </UnstyledButton>
    );
  }
  if (isMarkdown(a)) {
    return (
      <UnstyledButton aria-label={`View ${a.label}`} onClick={() => p.onReport(a)}>
        <AttachmentCard attachment={a} preview={<IconPreview icon={<FileText size={28} />} />} />
      </UnstyledButton>
    );
  }
  return (
    <UnstyledButton aria-label={`Open ${a.label}`} component="a" href={a.url} target="_blank">
      <AttachmentCard attachment={a} preview={<IconPreview icon={<FileText size={28} />} />} />
    </UnstyledButton>
  );
}

/// A non-image card's preview — the file kind's glyph on a tinted strip, with an optional badge in its corner.
function IconPreview(p: { icon: ReactNode; badge?: string }) {
  return (
    <Center bg={PLACEHOLDER_BG} c="dimmed" h={PREVIEW_H} pos="relative">
      {p.badge && (
        <Badge left={8} pos="absolute" size="xs" top={8} variant="light">
          {p.badge}
        </Badge>
      )}
      {p.icon}
    </Center>
  );
}

/// One uniform attachment card — the preview area on top, label + size strip below; `label` and `caption` replace them.
function AttachmentCard(p: { attachment: ResolvedAttachment; preview: ReactNode; label?: string; caption?: string }) {
  return (
    <Card padding="xs" radius="md" w={CARD_W} withBorder>
      <Card.Section>{p.preview}</Card.Section>
      <Text fw={500} mt={6} size="xs" truncate>
        {p.label ?? p.attachment.label}
      </Text>
      <Text c="dimmed" size="xs">
        {p.caption ?? fileSize.format(p.attachment.size)}
      </Text>
    </Card>
  );
}

/// An attachment's picture at the given fit and height, full width; an icon placeholder if the URL fails.
function SafeImage(p: { attachment: ResolvedAttachment; fit: "contain" | "cover"; h: number | string; radius?: "sm" }) {
  const [failed, setFailed] = useState(false);
  if (failed) {
    return (
      <Center bg={PLACEHOLDER_BG} c="dimmed" h={p.h}>
        <ImageOff size={24} />
      </Center>
    );
  }
  return (
    <Image
      alt={p.attachment.label}
      fit={p.fit}
      h={p.h}
      onError={() => setFailed(true)}
      radius={p.radius}
      src={p.attachment.url}
      w="100%"
    />
  );
}

/// An image full size in a modal.
function Lightbox(p: { attachment: ResolvedAttachment; opened: boolean; onClose: () => void }) {
  return (
    <Modal centered onClose={p.onClose} opened={p.opened} size="auto" title={p.attachment.label}>
      <Image alt={p.attachment.label} fit="contain" mah="75vh" src={p.attachment.url} w="auto" />
    </Modal>
  );
}
