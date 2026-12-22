# Product UI

The web UI for the Pump Up product — a React dashboard built with Mantine, Vite, and TypeScript, managed with aube (Node 24).

> **Doc policy:** this file is operating instructions — commands, verification flow, tooling gotchas. Authoring style (MVVM, Mantine idiom, library picks) lives in `.claude/rules/frontend.md` and loads automatically when you open a `.ts`/`.tsx`/`.css` file. Current-state records live in `tech-docs/current/`: `frontend-arch.md` (stack, MVVM, projection-over-event-log data layer), `frontend-screens.md` (every project, agent, run and workspace screen, including Logs).

## Stack

- **UI**: [Mantine](https://mantine.dev/) v9 · **Build**: [Vite](https://vite.dev/) · **Router**: wouter · **DI/observables**: `react-obsidian`
- **Testing**: [Vitest](https://vitest.dev/) + [React Testing Library](https://testing-library.com/docs/react-testing-library/intro) · **Stories**: [Storybook](https://storybook.js.org/)
- **Lint/format**: [Biome](https://biomejs.dev/), replacing ESLint + Prettier + Stylelint
- **Package manager**: [aube](https://aube.jdx.dev/) (Node runtime via mise)
- **Deployment**: the production build is copied into `backend/src/main/resources/static/` and served by the Spring backend (`WebConfig`, `BuildVersionInterceptor`) — there is no separate frontend server

## Commands

**Always `aube` / `aubr` / `aubx` — never `npx` or `bunx`**, even when docs say otherwise.

| Command | What it does |
|---|---|
| `aube install` | Install dependencies |
| `aubr dev` | Dev server at `https://localhost:5173` |
| `aubr build` | Production build to `dist/` |
| `aubr preview` | Preview the production build |
| `aubr test` / `test:watch` / `test:ui` | Vitest |
| `aubr typecheck` | `tsc --noEmit` |
| `aubr lint` / `lint:fix` | Biome check / safe auto-fix |
| `aubr format` / `format:check` | Biome formatter |
| `aubr validate` | typecheck + lint + test + build |
| `aubr storybook` | Storybook at `http://localhost:6006` |
| `aubr clean` | Remove `dist/` and `storybook-static/` |

Run `typecheck` and `lint` from `frontend/` — they cover the whole codebase, which is correct; don't try to scope them to one file. Also available as `mise run //frontend:<task>` for `dev`, `build`, `install`, `clean`, `test`.

Vitest runs in CI on every push or pull request that changes `frontend/**` (`.github/workflows/test-frontend.yml`, via `mise run //frontend:test`).

## Auth (Clerk)

`@clerk/clerk-js` (vanilla, loaded from Clerk's CDN) + `@clerk/ui` (the prebuilt components, bundled) + `@clerk/react` (hooks/components — the v6 package is `@clerk/react`, **not** `@clerk/clerk-react`).

- The `Clerk` singleton lives at `src/infra/auth.ts`; a `<script>` for `clerk.browser.js` + `await clerk.load({ ui })` runs in `lifecycle.startup()` **before React mounts**, and an unauthenticated visitor gets `clerk.redirectToSignIn()` to the hosted Account Portal (which hangs the bootstrap promise, so React never mounts unauthenticated)
- **One Clerk instance**: `auth.ts` loads it with the bundled UI (`clerk.load({ ui: { ClerkUI: ui.ClerkUI } })` from `@clerk/ui`) and `<ClerkProvider Clerk={clerk}>` reuses it. The UI must go in at our `load`: the provider skips it for an already-loaded instance ([clerk/javascript#8569](https://github.com/clerk/javascript/issues/8569)). Non-React code (the RPC token bridge, lifecycle) calls the `auth.ts` singleton; React code uses Clerk's hooks
- **clerk-js comes from Clerk's CDN, not the bundle**: the npm build is one 1.5 MB file that can't be tree-shaken. `auth.ts` loads `clerk.browser.js` from the Frontend API host in the publishable key (`clerk.pumpup.com` in prod), pinned to the installed `@clerk/clerk-js` version (`__CLERK_JS_VERSION__` from `vite.config.ts`), with an SRI hash of the installed `dist/clerk.browser.js` (`__CLERK_JS_INTEGRITY__`) — the CDN serves the same bytes. The package stays a dependency for its types and that version — upgrade it with `aube` as usual, and keep it on the same release as `@clerk/react` and `@clerk/ui`. Never pin the major alone (`@6`): it is a `no-store` 307 on every load
- **The provider takes the instance over one tick after mount**, so the whole app waits in `ClerkReady` (`App.tsx`, on `useAuth().isLoaded`) and every hook sees the real session and role on its first render. `<ClerkLoaded>` never re-renders for a preloaded instance — don't use it
- RPC bridge: `getAccessToken: async () => { const t = await clerk.session?.getToken(); if (!t) throw …; return t; }` with `onAuthFailure: () => clerk.redirectToSignIn()` — throwing in `getAccessToken` is the documented auth-failure signal. Components use Clerk's own hooks (`useUser`, `useClerk`, `useOrganization`), no custom wrapper
- **JWT shape**: the default session token, no JWT template. Standard claims (`o`, `azp`, `sts`) plus dashboard "Customize session token" additions (`email`, `phone`, `fullName`), validated backend-side in `ClerkJwtAuthenticationToken`. If you ever need a template, say so explicitly — it's testing-only today
- **Publishable key** is hardcoded per env in `src/infra/config.ts`, hostname-driven, same pattern as `posthogApiKey` (`pk_test_…` non-prod, `pk_live_…` prod). No `.env` file
- **Embedded Clerk screens all live under `/settings/*`** (`SettingsScreen`, one wouter `<Route nest path="/settings">`): `<UserProfile>`, `<OrganizationProfile>` (both `routing="path"` with an absolute `path` prop, Clerk's own navbar hidden), our own billing pane (`/settings/billing`, nested routes for the Metronome dashboards), plus a Mantine colour-scheme picker. `SETTINGS_SECTIONS` (`SettingsViewModel.ts`) drives both the rail and the inner `<Switch>` (`adminOnly` sections only for admins), and the view's `PANES` record is keyed by every section base, so a link can't exist without its pane and every section is deep-linkable (e.g. `/settings/organization/organization-api-keys`); bare or unknown falls back to Profile. **Rail hrefs are relative to the nest base** (wouter strips `/settings`) while Clerk `path` props stay absolute — that asymmetry is deliberate
- **The `appearance` prop must be a stable reference** — an inline `{...}` literal re-renders into a visible flash/restyle on every navigation. Ours are module-level consts in `ui/common/clerkAppearance.ts` (`settingsClerkAppearance`, `rootClerkAppearance`)
- Clerk's `UserProfile`/`OrganizationProfile` `cardBox` is a 2-col grid with a hardcoded 25%/75% split — to span full width without dead space override `appearance.elements.cardBox.gridTemplateColumns` to `"auto 1fr"` (or `"1fr"` when hiding the navbar via `appearance.elements.navbar.display: "none"`)

Boot also fetches `rpc.system.info` into `systemInfo` for the tenant + version constants.

## Regenerating backend types

Edit a `@Query`/`@Mutation`/`@Subscription` or its DTO records in `backend`, then run **`mvn compile -pl backend -am` from the repo root**. The APT processor rewrites `frontend/src/rpc/generated/{types.ts, client.ts}` and re-copies `runtime.ts`.

Commit that diff alongside the backend change so the frontend builds without Maven — CI `git diff --exit-code`s it. Never hand-edit `generated/`; treat it as the single source of truth for data models. An IDE build alone is not enough: APT runs incrementally and drops endpoints it didn't touch (see `backend/CLAUDE.md`).

## Previewing and verifying UI changes

The app gates on Clerk hosted login before React mounts, so verify against the running dev server with Claude in Chrome — `aubr dev` is already running in the user's signed-in browser, don't start your own.

1. Use the existing signed-in browser session; a new tab inherits Clerk's session cookie
2. Navigate to `https://localhost:5173/<route>` — **HTTPS**; plain http shows an error page. Re-navigate to reload. Component edits hot-reload via Vite HMR; `theme.ts` and other non-component modules need a full reload
3. Check the screenshot, visible page state, and console errors
4. Diagnose layout/scroll bugs by evaluating `clientHeight`/`scrollHeight`/`scrollTop` and injecting a tall spacer — don't guess from screenshots

- `tsc` / `aubr build` only prove a change compiles. **Don't claim a UI change works until you've seen it in this tab**
- After a programmatic `navigate`, the **first** click or keypress often doesn't register (the document needs focus) — click into the page once, or re-issue the action. Automation artifact, not an app bug
- Hover-revealed controls verify fine with a `hover` action then a screenshot — no click needed. Drive the actual checkbox state via the VM or URL if a click races the reveal
- If typed input is swallowed or a controlled input fights you, drive React directly: find the element's `__reactProps*` key and call its `onChange`. For `NumberInput`, set the native value via the `HTMLInputElement` value setter first, then `onChange({target: el, currentTarget: el})`
- **Transient UI (toasts, animations, popover open states) is unreliable to verify by screenshot timing — in a live session, ask me what I see** before building probe machinery. I'm the cheapest oracle
- Seed HITL test requests with `mise run //backend:seed` — the `Seeder` admin MBean on the running dev server, covering approvals, all eleven elicitation field arms, and terminal-state runs. Idempotent, so re-run freely. Inspect writes with mongosh — the collection is `db.event`, singular

## Project structure

```
src/
├── App.tsx                      # Root: providers stack (Mantine, QueryClient, PostHog)
├── Router.tsx                   # Wouter routes
├── main.tsx                     # ReactDOM bootstrap
├── theme.ts                     # Mantine theme config
├── common/                      # Shared types and utilities
├── graphs/                      # Obsidian DI graphs (ApplicationGraph)
├── infra/                       # Config, logger, queryClient, lifecycle (configureRpc)
├── models/                      # Client state as Observables (graph singletons)
├── pages/                       # Route-level page wrappers (thin)
├── rpc/generated/               # APT-emitted types.ts, client.ts, runtime.ts (do not hand-edit)
├── ui/
│   ├── common/components/       # Reusable UI components
│   ├── shell/                   # AppShell layout + navbar
│   └── screens/                 # Feature screens with MVVM pattern
├── services/                    # Domain services: backend writes + cache refresh (graph singletons)
├── hooks/                       # Shared hooks (reads, uploads, reports)
├── lib/                         # External library integrations
└── assets/                      # Images, fonts, etc.
```

Plus `test-utils/` and `.storybook/`. Use `ls`/`tree` for the current state rather than trusting this sketch.

## Gotchas

- **`.gitignore`'s `logs` entry is unanchored** — it matches any `logs/` dir including `src/.../logs/`, so files there are silently never staged. After creating a new directory, `git status` to confirm it's tracked
- **CSS files are excluded from Biome** (`!**/*.css` in `biome.json`) — its CSS parser can't handle PostCSS simple-vars (`$variable`). **Do not rename `.css` to `.scss`** to work around this: Vite routes `.scss` through Sass before PostCSS, which breaks Mantine's `rem()`
- **Biome comes from mise** (on PATH, ≈2.4.x), not a devDependency — `aubr lint` resolves the mise binary. 2.4+ is required for `experimentalEmbeddedSnippetsEnabled`; don't `aubx biome`, which can fetch a stale version that rejects the config
- **Don't blind-run `biome check --write --unsafe`** — the `useExhaustiveDependencies` unsafe fix strips intentional `useEffect` trigger deps (`[actionId]` → `[]`), silently breaking reset-on-change. Review unsafe diffs; for an intentional trigger effect add `// biome-ignore lint/correctness/useExhaustiveDependencies: <reason>` rather than dropping the dep
- **Editing JSX reflows lines** — changing identifier or prop lengths makes Biome re-wrap, so `aubr lint` fails on *format only*. `aubr lint:fix` resolves it. A trailing `Found 1 info` (schema `2.4.10` vs CLI `2.4.15`) is benign
- **`noDefaultExport` has overrides** for `vite.config.*`, `.storybook/**`, `*.d.ts`, and `*.story.tsx` — those inherently need default exports
- **Dev CORS needs `xfwd: true` on the vite proxy** — it forwards `X-Forwarded-Host/Proto/For` so Spring (`server.forward-headers-strategy: native`) reconstructs the original URL and the CORS filter sees same-origin, with no allow-list. Without it the browser's `Origin: https://localhost:5173` reaches Spring as cross-origin and is rejected. Same code path as a prod LB hop
- **`objectId(s)` (`@/rpc/runtime`) throws on non-24-hex** — an unguarded `objectId(routeParam)` drops the whole SPA to the root error boundary (`ErrorFallback`). Validate URL-param ids at the route boundary (render `NotFoundScreen`), not deep inside a VM
- **`useQueryFilters().set` uses `navigate(..., { replace: true })`** — query params update without history spam, so it's safe to drive selection/filter state (`?action=<id>`) on every click or keystroke and stays deep-linkable and back-able
- **FE↔BE build version handshake**: `vite.config.ts` hashes `src/` + `package.json` + `aube-lock.yaml` (16-char hex via `sha256sum`), injects it as `__FE_BUILD_HASH__`, and writes `dist/build-version.txt`. Prod packaging copies `dist/` into `backend/src/main/resources/static/`, so `BuildVersionInterceptor` reads the same hash and stamps `X-FE-Build-Hash` on every `/rpc/**` response. The runtime compares them, fires `onVersionMismatch` → flips the `versionStore` Observable → `<UpdateAvailableBanner>` appears. `"dev"` on either side short-circuits

## References

Prefer llms.txt over context7; ask first if unsure. You should already know most common libraries — reach for docs when you need code generation, setup, or configuration specifics.

llms.txt — [Mantine](https://mantine.dev/llms.txt) (also lists the hooks package and sibling libraries; hooks overview at <https://mantine.dev/llms/hooks-package.md>) · [Vite](https://vite.dev/llms.txt) · [React](https://react.dev/llms.txt) · [aube](https://aube.jdx.dev/) ([docs source](https://github.com/jdx/aube/tree/main/docs))

context7 ids — Mantine `llmstxt/mantine_dev_llms_txt` · Vite `llmstxt/vite_dev_llms-full_txt` · Remeda `remeda/remeda` · Wouter `molefrog/wouter` · TanStack Query `tanstack/query`

Other — [ui.mantine.dev](https://ui.mantine.dev/) higher-level components ([source](https://github.com/mantinedev/ui.mantine.dev/tree/master/lib)) · [Lucide icons](https://lucide.dev/icons) · [obsidian](https://wix-incubator.github.io/obsidian/docs/documentation/)
