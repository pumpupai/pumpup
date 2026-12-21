import { Container, Flex, Stack } from "@mantine/core";
import type { ReactNode } from "react";
import { CrumbBar, FillPageHeader, PageHeader, type PageHeaderProps } from "./PageHeader";

/// The width of the pages in a project's sidebar.
export const PAGE_WIDTH = 960;

type Props = Partial<PageHeaderProps> & {
  children: ReactNode;
  size?: number;
  fill?: boolean;
  fluid?: boolean;
  flush?: boolean;
  /// The app sidebar and the phone's bottom bar already name the page (a project's Home, Agents, Inbox, …): no
  /// title row, and the page's `actions` sit in the trail's bar.
  navNamed?: boolean;
};

/// Standard page shell — the trail's bar across the top (when there is a trail), then the shared header (title,
/// actions; absent without a `title`) over the body, at one width (1320) and one inset on every page. `fluid` spans the full width (wide tables);
/// `fill` gives a full-height, internally-scrolling body (e.g. live streams); `flush` drops the fill
/// body's padding for an edge-to-edge layout (e.g. a master-detail split).
export function Page(p: Props) {
  const { children, size, fill, fluid, flush, navNamed, title, ...header } = p;
  const showHeader = title !== undefined && !navNamed;
  const bar = header.crumbs && (
    <CrumbBar
      actions={navNamed ? header.actions : undefined}
      crumbs={header.crumbs}
      fluid={fluid}
      size={size ?? 1320}
    />
  );
  if (fill) {
    // The same centred column as a scrolling page, so the header lines up whatever the window width.
    return (
      <Flex data-page-fill direction="column" h="100%" mih={0}>
        {bar}
        <Container flex={1} fluid={fluid} mih={0} px={0} size={size ?? 1320} w="100%">
          <Flex direction="column" h="100%" mih={0}>
            {showHeader && <FillPageHeader title={title} {...header} />}
            <Stack
              flex={1}
              gap={flush ? 0 : "md"}
              mih={0}
              pb={flush ? 0 : "md"}
              pt={showHeader || flush ? 0 : "md"}
              px={flush ? 0 : "md"}
            >
              {children}
            </Stack>
          </Flex>
        </Container>
      </Flex>
    );
  }
  return (
    <>
      {bar}
      {/* Without a title row the body starts one side-inset (md) from the top, as a full-height page's does. */}
      <Container
        fluid={fluid}
        mb={{ base: "md", sm: "xl" }}
        mt={showHeader ? { base: "md", sm: "xl" } : "md"}
        px="md"
        size={size ?? 1320}
        w="100%"
      >
        <Stack gap="lg">
          {showHeader && <PageHeader title={title} {...header} />}
          {children}
        </Stack>
      </Container>
    </>
  );
}
