import {
  Anchor,
  Box,
  Breadcrumbs,
  Container,
  Divider,
  Group,
  Portal,
  Stack,
  Text,
  Title,
  useMatches,
} from "@mantine/core";
import { ChevronLeft, ChevronRight } from "lucide-react";
import type { ReactNode } from "react";
import { Link } from "wouter";
import { HAIRLINE } from "@/ui/common/surfaces";
import { CountBadge } from "./CountBadge";

/// One step of a page's trail; the last has no link (it is the page you are on).
export type Crumb = { label: string; href?: string };

export type PageHeaderProps = {
  /// The trail — project › Agents › agent › page — in the `CrumbBar` across the page's top. Omitted outside a project.
  crumbs?: Crumb[];
  title: ReactNode;
  /// Before the title (a project's icon).
  icon?: ReactNode;
  /// Beside the title, as a quiet count badge ("6 agents", the waiting count).
  count?: ReactNode;
  /// Under the title (a run's step and how it started).
  subtitle?: ReactNode;
  /// The page's controls, on the right of the title.
  actions?: ReactNode;
  /// The page's tabs, under the title as part of the header (an agent's Overview · Progress · …).
  tabs?: ReactNode;
  /// The phone's bars already name the page and reach its actions (a project's Home), so the header shows from `sm` up.
  phoneHidden?: boolean;
};

/// Every page's header, in one place and one shape — the title row with its actions (the trail is the page's
/// `CrumbBar`). A phone shows a back link to the parent instead, and only below the top level: the bottom bar
/// already reaches those.
export function PageHeader(p: PageHeaderProps) {
  const crumbBack = p.crumbs && p.crumbs.length >= 3 ? p.crumbs[p.crumbs.length - 2] : undefined;
  return (
    // The tabs sit `md` under the title row — the header's one spacing step, never tuned per page.
    <Stack gap="md" visibleFrom={p.phoneHidden ? "sm" : undefined}>
      <Stack gap="xs">
        {crumbBack && <BackLink crumb={crumbBack} hiddenFrom="sm" />}
        {/* The actions wrap under the title when the two don't fit on one line (a phone), so neither squeezes the other. */}
        <Group gap="sm" justify="space-between">
          <Group gap="sm" maw="100%" miw={0} wrap="nowrap">
            {p.icon}
            {/* Mantine's admin template size — a page title, not a hero; a step bolder than the sections under it. */}
            <Title fw={600} lineClamp={1} order={1} size="h3">
              {p.title}
            </Title>
            {p.count != null && <CountBadge>{p.count}</CountBadge>}
          </Group>
          {p.actions && (
            <Group flex="0 1 auto" gap="xs" maw="100%">
              {p.actions}
            </Group>
          )}
        </Group>
        {p.subtitle && <Box>{p.subtitle}</Box>}
      </Stack>
      {p.tabs}
    </Stack>
  );
}

/// The link back to the parent page, above the title.
function BackLink(p: { crumb: Crumb; hiddenFrom?: "sm" }) {
  if (!p.crumb.href) {
    return null;
  }
  return (
    <Anchor c="dimmed" component={Link} display="flex" hiddenFrom={p.hiddenFrom} href={p.crumb.href} size="sm">
      <Group gap="xxs" wrap="nowrap">
        <ChevronLeft size={16} />
        {p.crumb.label}
      </Group>
    </Anchor>
  );
}

/// The header at the top of a full-height page (`Page fill`, the run page) — the same inset as a
/// scrolling page's, so the trail and title never move between pages. Tighter on a phone, where height is scarce.
export function FillPageHeader(p: PageHeaderProps) {
  return (
    <Box flex="0 0 auto" pb={{ base: "md", sm: 24 }} pt={{ base: "md", sm: "xl" }} px="md">
      <PageHeader {...p} />
    </Box>
  );
}

/// The phone top bar's slot for a page's controls (`MobileHeader`).
export const PHONE_ACTIONS_ID = "phone-page-actions";

/// The page's trail in a bar across its top with a hairline under it, the height of the workspace top bar, its
/// text on the page's own column. On a page the sidebar already names, the page's controls sit on its right. A
/// phone has no bar: the controls go into its top bar, and the header's back link stands in for the trail.
export function CrumbBar(p: { crumbs: Crumb[]; actions?: ReactNode; size: number; fluid?: boolean }) {
  const phone = useMatches({ base: true, sm: false });
  return (
    <Box flex="0 0 auto" visibleFrom="sm">
      <Container fluid={p.fluid} px="md" size={p.size}>
        <Group gap="sm" h={52} justify="space-between" wrap="nowrap">
          <Breadcrumbs
            miw={0}
            separator={<ChevronRight color="var(--mantine-color-dimmed)" size={14} />}
            separatorMargin={6}
            visibleFrom="sm"
          >
            {p.crumbs.map((c) =>
              c.href ? (
                <Anchor c="dimmed" component={Link} href={c.href} key={c.href} size="sm" underline="hover">
                  {c.label}
                </Anchor>
              ) : (
                // the page itself — the one crumb without a link
                <Text fw={500} key="current" size="sm">
                  {c.label}
                </Text>
              ),
            )}
          </Breadcrumbs>
          {p.actions && (
            <Group gap="xs" ml="auto" wrap="nowrap">
              {p.actions}
            </Group>
          )}
        </Group>
      </Container>
      <Divider color={HAIRLINE} />
      {/* Mounted only on a phone, where the slot exists: Portal looks its target up once, at mount. */}
      {p.actions && phone && <Portal target={`#${PHONE_ACTIONS_ID}`}>{p.actions}</Portal>}
    </Box>
  );
}
