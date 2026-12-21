---
trigger: glob
globs: "frontend/**/*.ts, frontend/**/*.tsx, frontend/**/*.css"
description: "Frontend React SPA coding style, architecture, and house conventions."
---

# Frontend style

House picks for the React SPA. Lint-enforceable rules live in `frontend/biome.json` and fail the commit — don't restate them here. For anything not listed, match the surrounding file.

## Shape of the code

- OO isn't a dirty word in TS — classes over loose object literals. We like Angular and Spring/Jakarta EE application structure (DI, service layers, separation of concerns) more than idiomatic React
- **Layers, Angular/Spring style.** `ApplicationGraph` builds every object and injects it by parameter name:
  - **View** — JSX and presentation hooks; gets its view model injected
  - **View model** — a hook with the UI logic: form, validation, query reads, display data, pending flags, toasts, navigation
  - **Service** (`src/services/XService.ts`) — a class with no state for domain operations, usually a backend write and then the cache refresh that keeps every screen right. Constructor takes `rpc`; a graph singleton; no React
  - **Model** (`src/models/`) — a class that holds client state as `Observable` fields and the logic that changes it (`ChatTurns`, `WebPush`); a graph singleton
  - **`rpc`** — the client itself, injected like Angular's `HttpClient`. Only the graph, `src/services/` and `src/infra/` import `@/rpc/client` (Biome enforces it)
- **References**: `AgentNameViewModel` + `AgentNameForm` + `AgentService` (view model and service); `AppShellViewModel` + `ChatComposer` (model)
- **MVVM, one shape**: one `useXViewModel` hook per surface in `XViewModel.ts`, with `export type XVM = ReturnType<typeof useXViewModel>` above it. It takes `rpc` first, then its models, then its services, then its props. It reads with `rpc.x.useQuery` and writes only through a service, wrapped in TanStack `useMutation({ mutationFn: (v) => xService.op(v) })` for the pending flag; the toast and navigation go in its `onSuccess`. When the UI must act before the cache refresh (leave a deleted run's page, move the Inbox on), the service method takes a callback for it (`RunService.delete(run, leave)`, `RequestService.decide(input, onSent)`). It owns every other logic hook (wouter, Clerk, `useQueryFilters`, `useObserver`, `useForm`) and returns plain data, callbacks and lookup functions the view can call. `VM` names only these return types; a row or display shape gets a domain name (`MemberRow`, `RunFile`)
- **Every view model is registered on `ApplicationGraph`**: `@provides() useXViewModel(rpc: Rpc, xService: XService) { return (arg: Arg) => useXViewModel(rpc, xService, arg); }`. The view is `function InternalX(p: DependenciesOf<ApplicationGraph, "useXViewModel"> & {...})`, calls `p.useXViewModel(p.arg)`, and is exported as `export const X = injectComponent(InternalX, ApplicationGraph)`. Sub-components take `vm: XVM` or data props
- **A component needs a view model when both are true**: (1) it is a surface — a routed screen, a section of a screen, a modal form, or a menu; (2) it owns behaviour — a mutation, a form, derived or transformed data, our business logic, or more than one logic hook (`rpc`, router, auth, query params, observables)
- **Stays without a view model**: a component that takes only props and calls presentation hooks. A shared read a view needs as finished display data is a graph-provided hook instead (`useCredits`, `useBillingGate`, `useIsProjectOwner`); shared hooks live in `src/hooks/` and take `rpc` and models as parameters
- **A view calls presentation hooks only** (Biome enforces the imports): `useDisclosure`, `useMatches`, `useRef`, `useScroller`, `useHotkeys` bound to view-model callbacks, scroll-into-view effects, `useMantineColorScheme` / `useComputedColorScheme`, and the graph-provided hooks above
- **Per-row decisions are computed in the view model onto the row** (`SidebarAgent.active`), never with a hook in a mapped component
- **A view model never imports a view file** — `ApplicationGraph` imports every view model and every view imports `ApplicationGraph`, so that import is a cycle and `injectComponent` runs before the graph class exists
- **Humble view** — no data transforms in JSX. No inline `.map`/`.filter`/`.sort`, no chained ternaries, no render-helpers with logic. Derived lists, filter options, sort/drawer/modal/form state, and every `onX` callback live in the VM; the view destructures `vm` and renders
- **Where display text lives**: text that depends on data or state is built in the view model (a warning that names the affected items, a badge label, a button label per plan, a toast after a mutation). Text that never changes (field labels, headings, static placeholders) and everything visual (JSX, icons, sizes) stays in the view; a confirm modal's body built in the view model is the one exception. A pure mapping from a domain value to a label or colour, shared across screens, goes in a `*Display.ts` helper
- **Don't wrap trivial markup in a component.** A one-liner like `#{name}` belongs inlined. Reach for a component (+ CSS module) only when there's real layout or genuine reuse
- Clean domain names: name types for the domain (`Action`, not `MockRequest`). Never `Mock*`/`Fake*` on a **type** — mock-ness lives in the impl class (`FakeActionsService`) behind an interface
- Reusable components in `src/ui/common/`, feature screens in `src/ui/screens/`
- Function declarations at module level, arrows for inline callbacks only. Props typed as `type Props = {...}`, parameter named `p`. Named imports, except remeda (see Libraries). `@/` alias for `src/`, `~/` for project root
- **Arrows are one-liners** — inline callbacks and VM return-object bindings. A longer body is a function declaration: nested in the hook when it closes over hook state (a mutation), else at module level
- **File order follows call flow**: exported types (incl. `XVM = ReturnType<…>`) first, then the main exported hook or component, then each single-use helper directly after its caller — not a helpers block above it. An injected view is: imports, load-time consts, `type Props`, `export const X = injectComponent(InternalX, ApplicationGraph)`, `InternalX`, helpers
- Prefer multiple optional positional params over an `{ opts?: ... }` wrapper unless 3+ flags or named clarity matters
- One-line `///` comments only — same brevity discipline as Java, never multi-paragraph

## Before hand-rolling — check the library

The recurring review failure is reimplementing what a dependency ships. In order:

- **Mantine first.** Before writing any form-state / validation / gating / formatting / conversion logic, check `@mantine/form`, `@mantine/dates`, and the hooks package (llms.txt or the installed `.d.ts`). Touched-state tracking, required gating, and validators are all supplied
- **Check [ui.mantine.dev](https://ui.mantine.dev/) FIRST for every screen or section** — start from their template rather than hand-rolling, so we inherit their layouts ([source](https://github.com/mantinedev/ui.mantine.dev/tree/master/lib))
- **Platform built-ins next**: `Intl.NumberFormat` for number/percent formatting, native input types for format hints, `dayjs` (installed) for date parsing and format conversion
- **String-patching as business logic is a smell** — splicing, substring-matching, or `.replace`-ing to implement behaviour (mapping errors by substring, converting date formats by patching `" "`→`"T"`) means you've missed the proper primitive. Stop and find the parser or structured type
- No `setTimeout` for UI updates, no polling in components

## Styling

Desktop first, phone-usable: every screen must work under Mantine's `sm` breakpoint. Responsive = responsive style-prop objects (`{ base, sm }`), `hiddenFrom`/`visibleFrom`, and `useMatches` for a per-breakpoint value — no viewport media queries in CSS.

- **No inline `style={{}}`; prefer Mantine over CSS.** Use layout components (`Group`/`Stack`/`Flex`/`Center`/`Box`) and style props — not hand-written flexbox in a CSS module. A CSS module is only for what has no prop. Don't hardcode font-size/weight when a `size`/`fz`/`fw` token fits; let text inherit unless there's a reason not to
- **Style-prop cheat-sheet** — props exist for: `flex` (`flex="0 0 auto"` = `flex-shrink:0`), `mih`/`miw`/`maw`/`mah`, `pos`/`top`/`left`/`inset`, `h`/`w` (accept `calc()`/`clamp()` strings), `bd` (border — **all 4 sides only**), `bdrs` (radius), `lh="md"` (=1.55). **No prop** → `z-index`, single-side borders, `overflow`, `transform`, `pointer-events`, `transition`, `container`/`@container`, `:hover`/`[data-*]` — those stay in a CSS module
- **Reach for the component, not CSS**: separator → `<Divider />` (`orientation="vertical"` between columns); bordered rounded panel → `<Paper withBorder radius>`; clickable nav row → `<NavLink>` (themed in `theme.module.css`); hover+radius button → `<Button variant="subtle">`; letter badge → `<ThemeIcon>`. Responsive = viewport props `{ base, md }`/`hiddenFrom`; pane-width reflow = `@container` (no prop)
- **Theme-aware colour in a style prop**: *semantic* tokens are scheme-adaptive and fine as prop strings (`bg="var(--mantine-color-body)"`, `c="var(--mantine-color-text)"`, `--mantine-color-default-border`). *Shade* tokens are not — `bg="gray.0"`/`dark[6]` are fixed, so derive via `useMantineTheme()` + `useComputedColorScheme()`, or use `light-dark()` in a CSS module
- **Icons are Lucide** (`lucide-react`, installed) — PascalCase named exports, props are `size`/`color`/`strokeWidth` (not Tabler's `stroke`). Colour via a parent's Mantine `c` prop, not `color="var(…)"`: Lucide defaults `stroke="currentColor"` so the glyph inherits. Bare `c="blue"` → scheme-aware shade, `c="blue.6"` → exact. Filled dot needs `fill="currentColor"`
- Theme palette + fonts are a current-state record, not a rule: `tech-docs/current/frontend-arch.md`

### Mantine traps

- **`<ScrollArea>` needs a definite-height ancestor + `mih={0}` on the flex child**, else it grows instead of scrolling (a `fill` page body must be `h="100%"`, not `mih="100%"`). And do **not** wrap content that fills via `mih:100%`/`h:100%` — ScrollArea's inner wrapper is content-sized and collapses such children; use a plain `overflow:auto` Box there
- **`@mantine/form`**: (1) `form.initialize()` is once-guarded for VALUES only — every call still clears errors, so an unguarded seeding effect is an infinite render loop; guard with `if (data && !form.initialized)`. (2) Native `required` swallows submit before `form.onSubmit` validation runs — use `withAsterisk` + `<form noValidate>`. (3) `isNotEmpty` reads `false` as empty — exempt Switch/Slider from required rules. (4) `NumberInput` legitimately holds `string` states (`"1."`, unsafe bigints) — validate `typeof v === "number"` at submit, never coerce its onChange value
- **Mantine v9 (installed) can differ from the llms.txt docs** — e.g. `Collapse` uses `expanded`, not the documented `in`. When a prop is rejected, check `node_modules/@mantine/core/**/*.d.ts` or trust `aubr typecheck`

## Libraries

Use these rather than hand-rolling or reaching for a JS builtin:

- **`remeda`** for functional processing, always imported as `import * as R from "remeda"` — build derived data with `R.pipe(...)` in the VM. If you reach for a bespoke sort comparator, stop and use `R.sortBy` (or the component's own sorting). Likewise `R.clamp` over nested `Math.min(Math.max(...))`, `R.indexBy` over a `.find` inside a render loop
- **`obsidian`** (`react-obsidian`) for DI and observables that work from the non-reactive TS side. Client state is an `Observable` field on a graph-provided model, read via `useObserver(model.field)` in a view model. Only infra signals set before React mounts (`versionMismatched`, `liveConnected`, `toastNudge`) stay module-level. Don't roll a custom `useSyncExternalStore`
- **`wouter`** for routing — v3 uses regexparam, so `:name*` matches a SINGLE segment, not multi-segment. For embedded SDKs with their own internal routing (Clerk `OrganizationProfile`) use `<Route nest path="/x">`, which matches `/x` and its whole subtree under one stable mount; two separate routes unmount/remount on transition, visible as a flash
- **`mantine-datatable`** (v9) for dense sortable/filterable tables — let it own sorting/pagination (supply rows + controlled `sortStatus`/`onSortStatusChange`); needs `import "mantine-datatable/styles.css"`
- **`@/rpc/generated`** is the single source of truth for backend data models — never hand-edit, never redeclare the shapes

Library docs (llms.txt URLs, context7 ids, ui.mantine.dev, Lucide) are listed under References in `frontend/AGENTS.md`.
