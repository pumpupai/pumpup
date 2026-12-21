import { Anchor, Image, Spoiler, Table, Typography } from "@mantine/core";
import { ArrowUpRight } from "lucide-react";
import { type ComponentProps, useState } from "react";
import Markdown, { type Components, type ExtraProps } from "react-markdown";
import remarkGfm from "remark-gfm";
import { Link } from "wouter";
import logo from "@/assets/logo.png";
import { isAppPath } from "@/routes";
import classes from "./Markdown.module.css";

/// A document reads in Helvetica, a step softer than the page's text, a little loose (`lh="lg"`) for long replies.
const DOCUMENT_FONT = '"Helvetica Neue", Helvetica, Arial, sans-serif';
const DOCUMENT_INK = "light-dark(var(--mantine-color-gray-8), var(--mantine-color-dark-1))";
/// A link's ink: the primary colour, so links stand out from the text.
const LINK_INK = "var(--mantine-primary-color-filled)";
/// A link to one of our pages or docs pages: a grey chip in the text's colour.
const CHIP = { c: "var(--mantine-color-text)", className: classes.internalLink, underline: "never" } as const;
/// The public docs site, whose links are chips too.
const DOCS_ORIGIN = "https://help.pumpup.com";
/// How much of a long document shows before "Show more", in px.
const FOLD_HEIGHT = 300;
/// GitHub-flavoured Markdown, for tables.
const REMARK_PLUGINS = [remarkGfm];
/// Links as chips, and a table as Mantine's own `Table`.
const COMPONENTS: Components = {
  a: MarkdownLink,
  table: MarkdownTable,
  thead: ({ node: _, ...p }) => <Table.Thead {...p} />,
  tbody: ({ node: _, ...p }) => <Table.Tbody {...p} />,
  tr: ({ node: _, ...p }) => <Table.Tr {...p} />,
  th: ({ node: _, ...p }) => <Table.Th {...p} />,
  td: ({ node: _, ...p }) => <Table.Td {...p} />,
};

/// Markdown read as a document — a request's description, a project's or agent's instructions. With `fold`, a long
/// one shows its opening behind "Show more", fading out over its last lines while folded.
export function MarkdownDocument(p: { children: string; fold?: boolean }) {
  const text = (
    <Typography
      c={DOCUMENT_INK}
      className={`${classes.markdown} ${classes.document}`}
      ff={DOCUMENT_FONT}
      fz="md"
      lh="lg"
    >
      <Markdown components={COMPONENTS} remarkPlugins={REMARK_PLUGINS}>
        {p.children}
      </Markdown>
    </Typography>
  );
  return p.fold ? <Fold>{text}</Fold> : text;
}

/// A link to one of our pages: a chip that navigates inside the SPA. A docs page: a chip in a new tab. Another
/// site's: a new tab, with an arrow.
function MarkdownLink(p: ComponentProps<"a">) {
  const url = parseUrl(p.href);
  if (url?.origin === window.location.origin && isAppPath(url.pathname)) {
    return (
      <Anchor {...CHIP} component={Link} href={`${url.pathname}${url.search}${url.hash}`}>
        <LinkLogo />
        {p.children}
      </Anchor>
    );
  }
  if (url?.origin === DOCS_ORIGIN) {
    return (
      <Anchor {...CHIP} href={p.href} rel="noopener noreferrer" target="_blank">
        <LinkLogo />
        {p.children}
      </Anchor>
    );
  }
  // A backend URL on our origin (a webhook) is no page of ours: a plain link loads it.
  if (url?.origin === window.location.origin) {
    return (
      <Anchor c={LINK_INK} fw={500} href={p.href} underline="always">
        {p.children}
      </Anchor>
    );
  }
  return (
    <Anchor c={LINK_INK} fw={500} href={p.href} rel="noopener noreferrer" target="_blank" underline="always">
      {p.children}
      <ArrowUpRight className={classes.externalMark} size="0.9em" />
    </Anchor>
  );
}

/// A table in Mantine's default look, with an outer border. A wide one scrolls sideways instead of widening the page.
function MarkdownTable({ node: _, ...p }: ComponentProps<"table"> & ExtraProps) {
  return (
    <Table.ScrollContainer minWidth={0} type="native">
      <Table withTableBorder {...p} />
    </Table.ScrollContainer>
  );
}

/// The logo at the start of a link chip.
function LinkLogo() {
  return <Image alt="" className={classes.linkLogo} display="inline" h="0.75em" opacity={0.7} src={logo} w="auto" />;
}

/// The href against this page, or null when malformed (not `URL.parse`, which iOS 17 lacks).
function parseUrl(href: string | undefined): URL | null {
  try {
    return new URL(href ?? "", window.location.origin);
  } catch {
    return null;
  }
}

/// The "Show more" fold, marked expanded so the fade shows only while folded.
function Fold(p: { children: React.ReactNode }) {
  const [expanded, setExpanded] = useState(false);
  return (
    <Spoiler
      classNames={{ root: classes.fold, content: classes.foldContent, control: classes.foldControl }}
      expanded={expanded}
      hideLabel="Show less"
      maxHeight={FOLD_HEIGHT}
      mod={{ expanded }}
      onExpandedChange={setExpanded}
      showLabel="Show more"
    >
      {p.children}
    </Spoiler>
  );
}
