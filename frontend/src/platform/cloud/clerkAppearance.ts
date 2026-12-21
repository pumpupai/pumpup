/// `appearance` for the nested Settings page panes — full width + navbar hidden (our rail drives
/// nav), but natural height so the surrounding Mantine ScrollArea scrolls it (no forced 100% that
/// would collapse inside ScrollArea). Module-level so the reference is stable across re-renders —
/// Clerk treats a fresh `appearance` object as a deep prop change and re-applies styles (flash).
export const settingsClerkAppearance = {
  elements: {
    rootBox: { width: "100%", maxWidth: "none" },
    // Clerk's white card, edged with our cards' hairline instead of its own shadow, so it doesn't float on the page.
    cardBox: {
      width: "100%",
      maxWidth: "none",
      gridTemplateColumns: "1fr",
      border: "1px solid var(--pu-card-border)",
      boxShadow: "none",
      // Clerk fixes its card's height; as tall as its content instead, so it doesn't run on past it.
      height: "auto",
    },
    card: { width: "100%", maxWidth: "none" },
    scrollBox: { border: "none", boxShadow: "none", borderRadius: 0, height: "auto" },
    pageScrollBox: { height: "auto" },
    navbar: { display: "none" },
    navbarMobileMenuRow: { display: "none" },
    // No leave / delete org: a user without their pinned org can't sign in, and delete cancels billing.
    profileSection__organizationDanger: { display: "none" },
  },
};

/// App-wide Clerk theme baseline. Module-level so the reference is stable (see note above).
export const rootClerkAppearance = { theme: "simple" };
