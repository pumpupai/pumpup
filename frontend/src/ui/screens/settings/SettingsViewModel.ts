import { platformHooks } from "@platform/hooks";
import { useLocation } from "wouter";
import type { Rpc } from "@/graphs/ApplicationGraph";
import { useIsAdmin } from "@/hooks/useIsAdmin";

/// One settings section: the rail links targeting the pane mounted under `base` (a single auth-provider
/// surface whose own path routing selects the sub-tab, or one of our core panes). The view's `PANES`
/// is keyed by every `base`, so a link can't exist without its pane. Hrefs are relative to the `/settings` nest base
/// (wouter strips it); auth-provider `path` props stay absolute. Sections sharing a `heading` render under one
/// rail header.
export const SETTINGS_SECTIONS = [
  {
    heading: "Account",
    base: "/account",
    authPane: true,
    links: [
      { label: "Profile", href: "/account" },
      { label: "Security", href: "/account/security" },
    ],
  },
  {
    heading: "Account",
    base: "/preferences",
    links: [{ label: "Preferences", href: "/preferences" }],
  },
  {
    heading: "Organization",
    base: "/organization",
    authPane: true,
    links: [
      { label: "General", href: "/organization" },
      { label: "Members", href: "/organization/organization-members" },
      { label: "API keys", href: "/organization/organization-api-keys" },
    ],
  },
  {
    heading: "Organization",
    base: "/projects",
    adminOnly: true,
    links: [{ label: "Projects", href: "/projects" }],
  },
  {
    heading: "Workspace",
    base: "/mcp",
    links: [{ label: "MCP Connections", href: "/mcp" }],
  },
  {
    heading: "Workspace",
    base: "/skills",
    links: [{ label: "Skills", href: "/skills" }],
  },
  {
    heading: "Workspace",
    base: "/secrets",
    links: [{ label: "Secrets", href: "/secrets" }],
  },
  {
    heading: "Workspace",
    base: "/slack",
    cloudOnly: true,
    links: [{ label: "Slack", href: "/slack" }],
  },
] as const;

export type SectionBase = (typeof SETTINGS_SECTIONS)[number]["base"];

export type SettingsVM = ReturnType<typeof useSettingsViewModel>;

/// The settings rail: the sections the caller may see (admin-only ones for admins), with the active link marked, and
/// the same links as select options.
export function useSettingsViewModel(rpc: Rpc) {
  // Nest-relative, so it is one of the option values (bare `/settings` redirects to `/account`).
  const [location, navigate] = useLocation();
  const isAdmin = useIsAdmin();
  const billingStatus = rpc.billing.status.useQuery({}, { enabled: platformHooks.billingEnabled });
  const billingPortalUrl = platformHooks.billingEnabled ? (billingStatus.data?.portalUrl ?? null) : null;
  const visible = SETTINGS_SECTIONS.filter(
    (s) =>
      (isAdmin || !("adminOnly" in s)) &&
      ((!("authPane" in s) && !("cloudOnly" in s)) || platformHooks.cloudSettingsPaths.has(s.base)),
  );
  const sections = visible.map((s, i) => ({
    heading: s.heading,
    base: s.base,
    authPane: "authPane" in s,
    showHeading: i === 0 || visible[i - 1].heading !== s.heading,
    links: s.links.map((l) => ({ ...l, active: location === l.href })),
  }));

  const activeLink = sections
    .filter((s) => !s.authPane)
    .flatMap((s) => s.links)
    .find((l) => l.active);

  function onSelectSection(href: string) {
    if (href === billingPortalUrl) {
      window.open(href, "_blank", "noopener,noreferrer");
      return;
    }
    navigate(href);
  }

  return {
    location,
    defaultPath: platformHooks.defaultSettingsPath,
    /// The pane's title — the active link's label; null off any link and on auth-provider panes, which title themselves.
    title: activeLink?.label ?? null,
    billingPortalUrl,
    onSelectSection,
    sections,
    options: mkSectionOptions(visible, billingPortalUrl),
  };
}

/// The rail as flat options for the phone-width select ("Organization · Members").
function mkSectionOptions(sections: readonly (typeof SETTINGS_SECTIONS)[number][], billingPortalUrl: string | null) {
  const options: { value: string; label: string }[] = sections.flatMap((s) =>
    s.links.map((l) => ({ value: l.href, label: `${s.heading} · ${l.label}` })),
  );
  if (billingPortalUrl) {
    options.push({ value: billingPortalUrl, label: "Billing · Manage billing" });
  }
  return options;
}
