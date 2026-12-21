# Frontend — architecture

The web SPA: the stack and the patterns that every screen shares. The screens are in `frontend-screens.md`. Authoring rules and style are in `frontend/CLAUDE.md` and `.claude/rules/frontend.md`.

## Stack

- React 19, Mantine v9, Vite, Biome, strict TypeScript. The package manager is **aube** (`aube`, `aubr`, `aubx`); Node comes from mise.
- Routing: `wouter` (`Router.tsx`). Auth: Clerk, gated before React mounts (`auth.md`).
- Server state: the generated RPC client over TanStack Query and SSE ([jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md), `rpc-fe-be.md`).
- Dependency injection: Obsidian (`ApplicationGraph`, `injectComponent`). The graph builds the `rpc` client, the services and the models, and injects them into view models. Infra signals that are set before React mounts stay module-level Observables (`versionMismatched`, `liveConnected`). `remeda` for derivations.
- **Boot** (`infra/lifecycle.ts` `startup()`, before React mounts): Clerk load, `configureRpc`, DI, `connectBE` (the `system.info` call, which provisions a first-login tenant and user), `startLive`. The order matters: put anything new after `connectBE`, or it races first-login provisioning.

## Theme

A static Mantine theme (`theme.ts`) built from Tailwind colour ramps (`theme/tailwindColors.ts`), which replace Mantine's named colours in place. The neutral is a warm `olive`. The font is self-hosted Inter (variable). In the light scheme, `src/lightTheme.css` overrides the neutral surfaces, the paper ramp and `primary` with a cool near-white grey and a near-black primary ("Ash"); dark mode keeps the theme as is. Project icons are Lucide names, drawn by `ProjectIcon`.

The primary colour is a virtual colour, `primary`: `olive` in light mode and the reversed ramp in dark mode, so dark mode has a light button with dark text. It must be virtual: a plain ramp gives the wrong contrast in one scheme, and a per-scheme `primaryShade` would shift the default shade of every other colour.

Filled buttons have a raised look and inputs a soft shadow (`theme.module.css`). Secondary buttons stay flat, so the primary action stands out.

## MVVM with a humble view

- Every surface that owns behaviour (a routed screen, a screen section, a modal form, a menu) is a `useXViewModel` hook in `XViewModel.ts` plus a view exported through `injectComponent`. Every view model is registered on `ApplicationGraph`.
- The view model gets `rpc`, then its models, then its services, as parameters from the graph. It reads through `rpc` queries and owns every logic hook (wouter, Clerk, `useQueryFilters`, `useForm`), all derived data and every `onX` handler; toasts and navigation stay here.
- A service (`src/services/`) is a class with no state, a graph singleton: a domain operation, usually a backend write and then the cache refresh. Every write goes through one. A model (`src/models/`: `ChatTurns`, `ChatComposer`, `WebPush`, `Inbox`) is a graph singleton that holds client state as Observables.
- The view calls presentation hooks only (`useDisclosure`, `useMatches`, refs), plus the graph-provided hooks for shared display data (`useBillingGate`, `useIsProjectOwner`), and does no data transforms in JSX. Biome bans `@/rpc/client` outside the graph, the services and `infra/`, and bans logic imports in views.
- A view model never imports a view file; that is an import cycle through `ApplicationGraph`.
- No view model for a component that takes only props.
- View state that should be deep-linkable is in the URL: `useQueryFilters` writes query params with `replace`.

## Data layer — a projection of the backend event log

- The backend is an append-only event log. **The frontend is a read model, never a store of mutable rows.** Status is derived, never stored.
- View models call `rpc.<prefix>.<method>.useQuery()` / `.useMutation()` directly. TanStack Query, keyed by procedure and arguments, is the store.
- A write is `mutate(...)` then `invalidate()` on the queries that depend on it; never an edit of a row in place.
- Components use the generated types directly and switch on the backend's discriminator (`payload.type`). Do not re-encode a backend enum into a frontend one. Mapping is only for derived values and for presentation (icon, label, colour).
- `src/rpc/generated/` is committed and never edited by hand.

## Live updates — the nudge stream

Changes by other actors (agent turns, scheduled and webhook runs, other users, assistant edits) reach every open tab within a second, with no polling. `infra/live.ts` opens `live.watch` (`rpc-fe-be.md`) for the life of the tab and turns each nudge into query invalidations: a `Run` nudge invalidates the run queries, `Agent` the agent queries, `Billing` the billing status, `McpConnections` the connection list. A `Toast` nudge shows a toast instead (`notifications.md`).

- **Reconnect** — the stream reopens after a server close (shutdown, the load balancer's 1-hour cap) and backs off on errors. Nudges sent while it was down are lost, so every reopen invalidates all RPC queries and the tab catches up by refetching.
- `liveConnected` drives the "Live" / "Reconnecting…" status in the workspace menu.
- A mutation still does its own `invalidate()`, because the stream may be down.
- `Toast` is the one nudge with text for the user, the request and exception toasts. Every other notification is Knock's job.

## Shell

- `AppShell` (`useAppShellViewModel`) frames every page: on a desktop the project rail at the left (`NavbarSimple`, `useNavbarViewModel`) and, inside a project, the project pane at the right (`ProjectPane`, `useProjectPaneViewModel`); on a phone a top bar and, inside a project, a bottom bar (`frontend-screens.md`). The workspace menu behind the logo has the signed-in user, settings, logs, members, help, log out, and the version and live status. The shell's view model sets the org-wide waiting count in the tab title and the favicon badge, and remembers the project in the URL for `/`.
- **The rail** — on a desktop, a 76px rail on every page (`NavbarSimple`, `useNavbarViewModel`): the logo's workspace menu, "Build new project", then each project as its icon (its name in a tooltip, its waiting runs as a badge or an unread chat reply as a dot), in an order dragged into place and kept in this browser's local storage (`useProjectOrder`; new projects go last; native drag events, tooltips off mid-drag), then Install and Help at the foot. Right-clicking a project the user owns opens its menu: Settings, and Delete project (asks first; `useDeleteProject`, shared with the project's settings, which goes Home when the user is in the deleted project). "Build new project" is a dashed slot; while its page is open it fills and its outline darkens but stays dashed, unlike an open project's solid tile. The waiting runs come from one tenancy-wide query shared with the tab title (`useWaitingRuns`).
- The shell behaves like a native app (`AppShell.module.css`): the page has no overscroll bounce or pull-to-refresh; taps on a phone don't flash; the rail, pane and phone bars, and every button, tab, menu item and switch, don't select as text (content does); buttons, tabs and menu items show the arrow and only links show the hand (with the theme's `cursorType: "default"` for switches and checkboxes); and scroll tracks are clear with a muted thumb, so a kept gutter takes the surface's colour. The native right-click menu stays.
- Under Mantine's `sm` breakpoint there is no rail or pane. Phone layout uses Mantine's responsive props and `useMatches`, never a media query in CSS.
- **Settings** is a nested page at `/settings/*`: a rail beside the active pane. The panes are Clerk's embedded profile and organization screens, MCP connections, secrets, Slack, Notifications (Knock's hosted preference center), the colour scheme and, for admins only, Projects (the takeover, `auth.md`). `SETTINGS_SECTIONS` drives both the rail and the routes, so every section has its own URL. In Cloud, Billing is an external link (`portalUrl` from `billing.status`) that opens the Control Plane billing portal in a new tab (`billing.md`).
- **Build-version handshake** — Vite hashes `src/` and the lockfile into the build; the backend stamps the hash it was built with on every response. A mismatch shows the update banner (`build.md`).
- **Install** — `@khmyznikov/pwa-install`, appended to `body` outside React once boot succeeds (never over the boot spinner), loaded lazily and skipped in the installed app. An inline script in `index.html` holds Chrome's install prompt until then. It opens by itself wherever install is possible; once closed it stays away for a week (`use-local-storage` plus our timestamp in `doExpireInstallDismissal`). The menus' Install item and push's iPhone gate force it open (`useInstall`). It needs `manifest-url`: its default is `/manifest.json`. "Installed app" is any display mode but `browser` (`INSTALLED_APP_QUERY`): the manifest's `minimal-ui` override means Chromium installs never match `standalone`. PostHog's `pwa_installed` person property marks a user who opened the installed app.
- **Notifications** — the Knock feed of agent notes around the shell, its toasts and the Inbox tab (`notifications.md`).
