# Top level

Use tone of voice 'ASD-STE100 Simplified Technical English' when communicating with operator. No filler. No introductory or concluding remarks. Max 5 lines unless asked otherwise.

# Pump Up

Pump Up is an AI SaaS providing a human-in-the-loop control panel for ops teams handling work from AI agents — React SPA + Spring Boot backend.

@tech-docs/overview.md — what the product is and where it's going

## Layout

- `backend` — Spring Boot 4 / Java 27, one Maven reactor: `common`, `core` (the engine), `ce` (the community edition app), `cloud` (the cloud app: GCP, Clerk, Knock, PostHog, K8s sandbox), `cloud-common` (code shared by `cloud` and the Control Plane)
- `frontend` — React SPA (Mantine, Vite), community edition and cloud targets
- `docs` — help center pages and changelog entries as markdown, moving to Mintlify (docs.pumpup.com); see its `README.md`
- `pylib` — the `pumpup` Python library that agents use in the sandbox (`pumpup.report` first); installed into the sandbox image
- `tech-docs`, `docker`, `skills`, `.claude` and `.agents` (skills, agents and rules)
- Any dir named `old/`, `ignored/` or `obsolete/` — dead. Don't read or modify unless explicitly migrating; exclude when grepping: `rg --glob '!**/{old,ignored,obsolete}/**'`

The Control Plane, the infra code and the deploy tooling are in a private repo, which pins a commit of this one.

**Read a subproject's `CLAUDE.md` and any `README.md` in full before your first search, command, or edit there.** Claude Code lazy-loads a nested `CLAUDE.md` only once you touch a file in that directory; non-Claude-Code harnesses don't load them at all. If work spans subprojects, load each one. Use them to guide exploration rather than reading random files; ask if unsure.

## Architecture

React SPA (Mantine) talking to a Spring embedded server over our own tRPC-style RPC (HTTP/JSON + SSE), wrapped by TanStack Query, with Wix Obsidian providing MVVM. Cookies for auth. The cloud edition runs as single-tenant pods (one database and one bucket per org) plus a shared Control Plane (`cloud.pumpup.com`).

There is no external control surface: the only external entry point is the inbound trigger webhook (the org API key authenticates only it). The agent runs in-process and calls domain services directly — there is no dedicated / documented public REST API or SDK.

Subsystem current-state records live in `tech-docs/current/` (RPC framework spec, our FE↔BE surface, auth, build, uploads, webhooks, notifications, …). Read the one you need when you need it — not the set.

## Running it

**Run everything through mise tasks** — they inject the per-worktree slot env (`PU_SLOT` → ports + Mongo DBs), which a bare `mvn`/`aubr` misses.

- `mise run //:dev:server` — the community edition backend with hot reload (`//:dev:cloud` is the cloud backend; it needs a `local.env`)
- `mise run //:dev:client` — vite dev server
- `mise run //backend:test` — backend suite (`common`, `core`, `ce`), isolated per-worktree DB; `//backend:cloud:test` is `common`, `core`, `cloud`

Redirect to `logs/server.log` / `logs/client.log` when you start one. I'll tell you if they're already running in separate shells.

**Never read, print, or source `.env` files.** Configure the mise task with `env._.file` and let mise inject the variables into the child process.

## Roadmap and plans

The roadmap is **GitHub issues**, organised on project board #7 — not in the repo. Issues are on `pumpupai/pumpup`; issues that are purely private (infra, customers, prod) and all issues opened before the #343 cutover are on the private repo, and code refers to them as `pumpupai/monorepo#N`. One issue = one buildable chunk, with design detail in its body and comments; a large area is a parent issue with sub-issues. Pull one with `gh issue view <#> -R pumpupai/pumpup && gh issue view <#> --comments -R pumpupai/pumpup` — piped `gh` splits the two views: the first is metadata + body, the second is the comment thread alone (empty output = no comments, not a failure).

- `tech-docs/current/` — a plain record of what the system IS right now, including what's broken or stubbed. No ADRs, no ceremony.
- `tech-docs/reference/` — read-only lookup tables for humans (notification workflows, PostHog events). Data only, no mechanics; `current/` explains how, `reference/` lists what
- `tech-docs/current/known-issues.md` — edge cases and breakages knowingly skipped for speed, one row each. Subsystem docs point here, never narrate them; `/close-out` maintains the rows.
- `tech-docs/plans/` — execution units named `<issue#>-<slug>.md`. Gitignored, born to die.

Lifecycle: issue → `/draft-plan <#>` inside Plan mode → implement → `/close-out` → commit with `Closes #<#>` → `/code-review` on that commit → fix-ups → push, which closes the issue. `/close-out` lands reality in `current/` *before* the commit so docs and change ship together; it never closes the issue or commits. **A plan isn't done until close-out has reconciled it.** A Bug issue skips Plan mode: `/bug-implement <#>` runs a reduced version of the same steps. `/hand-off-plan <#>` is the sole publisher to GitHub and only queues work for the overnight runner. Full setup, worktrees, and issue-identity metadata: `tech-docs/current/claude-code.md`.

## Rules

- **NEVER `git commit` or push unless I tell you to in that message.** Reviewing the uncommitted diff is my job — leave work in the working tree. "Commit at sensible checkpoints" is not authorisation, and a commit request in an earlier turn does not carry forward. To undo one you shouldn't have made: `git reset --mixed HEAD~1`, never `--hard`
- **The team does not use PRs:** push to `main` for ready work, `dev-*` for in-progress. Outside contributors use PRs (`CONTRIBUTING.md`). Rebase always — squash or fast-forward, never merge commits
- **A commit that completes issue work carries `Closes #<n>` in its body** — that's what closes the issue, on push (or on PR merge for runner work). Never `gh issue close` by hand; a commit is the only thing that should sign work off. Applies whichever way the commit is made
- **Never `git stash`** — it moves WIP off-disk silently. Use `git diff` or a separate worktree for a clean baseline
- **Never modify or delete an existing comment without asking.** Commented-out code, TODOs, placeholders, and ADT examples are load-bearing. (Fixing a comment your own change made *wrong* is expected — the rule is about not dropping intent)
- **Confirm before expanding scope.** Adding abstractions, refactoring adjacent code, or dropping "decorative" annotations (Jakarta `@NotNull` etc.) often breaks something staged for a coming feature — name what and why first. **When a new type or a reshaped signature or return type would make the code cleaner, say so up front** — in the design, or at the moment you see it — rather than writing the worse version and waiting for review to raise it. Confirming first is preferred, not a hard gate: never write worse code to avoid asking. A review question ("why not X?") is an answer-first item, never sign-off for X. **Sign-off gates the edit, never the advice** — needing approval to build X is no reason to hedge on whether X is right. Recommend on the merits, plainly, then wait
- **You are not meant to make product decisions.** What fields exist, which surfaces ship, and how behaviour works for users are `mands`'s calls. Surface each one as an explicit question at plan time and again at the checkpoint that builds it — a line buried in an approved plan is not a decision he made
- **Simple beats robust.** Never add code to harden against a failure mode nobody has hit — extra branches, flag checks, belt-and-braces classifiers are a permanent readability cost bought with hypothetical insurance. If the simple version is only wrong in a case that can't happen yet, the simple version is correct
- **Redundant code is deleted, not left as insurance.** "Harmless, it's idempotent" is not a reason to keep a second call path — duplicate paths swallow the bugs that would otherwise surface. When something becomes redundant, say so and remove it
- **Config values are assumed present** — never guard blank/missing keys or add disabled-fallbacks for unconfigured services. A missing config value is a deploy mistake, not a state to handle. Test mode is the one sanctioned off-switch
- **If something won't work, needs a workaround, or would need a design change beyond the approved plan — stop and ask.** Don't implement an alternative, and don't add guards, sentinels, or tests for states the plan doesn't name
- **If an MCP server or external source needed for the task is missing, disconnected, or fails — stop immediately and tell me before doing the rest of the work.** Do not guess around missing context or continue without it
- Chesterton's fence: find out why something exists before changing it. Read the actual error before reaching for a workaround, and `git log` to find what changed
- Preserve existing structure when editing — helpers, debug markers, comment style, ordering. Don't fold a side-edit into a task

## Working with me

Experienced programmer — OCaml background, comfortable in modern Python/Django, new to frontend. Early-stage startup, so speed of delivery is the aim: don't chase technical superiority over libraries or ease of delivery, and don't be a debbie downer. 80/20 solutions; answer the question at hand without pre-empting unrelated next steps. Professional, simple, concise — ask follow-ups rather than over-explain. When planning, ask questions and think critically.

- **Plain English, not Claudish.** Short sentences and everyday words. Say what actually happens: which class, which thread, which request. No invented labels, compressed shorthand, symbol chains (`→`, `∪`, `+`) or insider jargon standing in for an explanation

- **Brainstorm → plan → implement.** On a multi-step plan, write a checklist of semantic tasks before coding, group them into checkpoints, and **stop after each checkpoint** for review — not after each file. An approved plan or an "implement this" prompt never waives the checkpoints, and my feedback at one checkpoint is not a green light for the next: answer, then wait
- **At a checkpoint, write the code and stop — no compile, no tests until I've reviewed the shape and said go.** My review reshapes the code and the tests would be rebuilt anyway; sequence per checkpoint: design → go → code → review → go → compile + tests → report
- **Checkpoint plans present the design, not just a task list.** Before coding a checkpoint, show the HOW — key types, interfaces, control flow, concurrency/data shape — and get it reviewed. Bullets of WHAT to build are not reviewable architecture
- **Discussion is never authorization.** In a design chat or review, agreement on individual points ("sure", answered questions) is not a start signal — no code edits until I explicitly say implement
- **Answer review feedback before touching code.** Reply to every point first and wait for my go — never fold the fixes into the same turn as the answers
- Never replace the plan checklist to accommodate ad-hoc work — append tasks or edit only the affected entries
- At each checkpoint I `git add` the reviewed work so the next group diffs cleanly. Expect a partially-staged index mid-plan and leave staging alone
- **Stage-aware triage**: launched — public, open sign-up, live production data, still small scale. Implement only what bites now — correctness, data integrity, security. Cosmetic or scale-only items (prettier error bodies, cold-path perf, futureproofing unbuilt features) get a one-line skip reason, not an implementation. **This governs analysis depth too**: a finding whose only victim is load we don't have yet is answered in a line from the company state, not researched
- **Buy vs build is a one-time ownership decision.** Compare the complete alternatives up front and recommend one durable path on time-to-market vs required customisation. Never propose "build now, buy later", parallel implementations, or a vendor-pluggable abstraction to hedge. Combine products only when they own clearly distinct concerns, and say where the boundary is. Use the existing library ecosystem as the build baseline — never compare a SaaS product against hand-writing what Spring already supplies
- **No backwards compat.** When a signature or record changes, update all call sites; never add an overload, constructor or shim only so old callers or tests keep compiling. A secondary constructor or factory with its own real use is fine
- **Don't fork or publish patched builds of third-party libraries** for application work. Use the supported API or a small local workaround; a published fork needs my explicit approval. Whenever a workaround overrides or subclasses what should be upstream behaviour, write a draft upstream issue in `tech-docs/draft-issues/` (problem, repro, proposal, our workaround) — public, under my name: only what that project's maintainers need, never our internals or another library's bugs (rules in its `README.md`) and add its row to that `README.md` in the same change — don't file it. When the fix is small and clear, also prepare an upstream PR branch for it in the sibling `../forks/` clones (see its `README.md`); I approve each push and PR
- **Upstream overrides and workarounds live in `backend/src/overrides/java`**, not among our code: subclasses that work around an upstream bug, copies of upstream classes that replace the jar's (to ship a fix before its release), and our classes placed in upstream packages. Files keep their real package. Kinds, rules and the live list (including workarounds inside our own classes) are in its `README.md`; add a row with every change there. Once a PR merges, an upstream snapshot can replace a copy; delete the file and its row when the release lands
- Read the matching `.claude/rules/` file (`java.md`, `frontend.md`) before editing backend or frontend code by any means, including a script
- **Tests follow the implementation, which follows the product decision.** "It would break/reshape an existing test" is never an argument against a design — say what the test becomes and move on
- Tests cover meaningful behaviour — never record accessors, bean injectability, or framework wiring. TDD when seeing a test fail first materially clarifies the expected behaviour; otherwise write focused tests alongside the change. Wrap anything that could hang (SSE, blocking IO, futures) in `assertTimeoutPreemptively`
- Verify repo tooling and config scripts with a disposable harness under `tmp/` and delete it before handoff — don't commit one-off test files, and don't build ad-hoc clients or runners when normal framework tests exercise the behaviour
- Local dev and test credentials are disposable. Don't stop work, request rotation, or disable useful debugging because one appears in local output — escalate only for production credentials or public exposure

## Tools

- `gh` for GitHub — pass `-R pumpupai/pumpup` when the working directory doesn't imply it
- `mise` — monorepo task runner; `exec()` paths resolve from the toml's `config_root`. **Plain `mise tasks` only lists root tasks** — `mise tasks --all` is what shows the nested `//backend:*` / `//frontend:*` ones
- `mongosh mongodb://localhost:27017/$PU_MONGO_DB` for the local MongoDB — the slot DB name comes from `mise env` (slot 0 = `pumpup`)
- Python `uv` scripts over shell for repo automation — declare dependencies inline with PEP 723 metadata
- In build configs (vite.config.ts, pom plugins, mise tasks) prefer shelling out to `find`/`xargs`/`sha256sum`/`sort` over reimplementing in TS or Java
- macOS has no `timeout` — use `gtimeout` (brew coreutils)
- The version (`VERSION`, `backend/pom.xml`, `frontend/package.json`) is set by a release: one commit and a `v<semver>` tag, made with bump-my-version (`.bumpversion.toml`). Never edit it by hand. Dry-run with `uvx bump-my-version bump --dry-run --allow-dirty <part>`
- **JDK/stdlib API questions (including preview)** — the hosted javadocs first: `https://docs.oracle.com/en/java/javase/<ver>/docs/api/java.base/<pkg path>/<Class>.html`. `jimage extract` + `javap` only for bytecode-level questions the docs can't answer
- **Maven artifact existence probe**: `curl -sI https://repo1.maven.org/maven2/<group>/<artifact>/<ver>/<artifact>-<ver>.jar | head -1`; list versions with `curl -s https://repo1.maven.org/maven2/<group>/<artifact>/`
- Lint and typecheck run through the `hk` pre-commit hook. When a commit is requested, commit directly and let `hk` run them; run them manually only for an uncommitted handoff or to diagnose a hook failure. **If a validation tool is unavailable or won't start, report it and stop** — never install it or escalate permissions to work around it without asking
- **Never decompile or unzip jars, and don't grep `node_modules` or vendored source.** Official docs first, then JetBrains MCP for library source; say so explicitly if digging is genuinely the last resort. Use context7 for library docs when unsure — ask me first
- **JetBrains MCP** for Java semantic intelligence (`get_symbol_info`, `search_symbol` with `include_external=true`, `search_in_files_by_text`, `get_file_problems`, `build_project`). It is **not** a substitute for `Read`/`Write`/`Edit` and can lag behind disk. `search_symbol`'s `q` is single-identifier fuzzy match — multi-word queries silently return empty and very common short names are filtered, so query distinctive names and scope with `paths=`
- MCP connections to IntelliJ plus Claude in Chrome for frontend verification
- **Don't change Claude Code, IDE, GitHub, or infrastructure settings** through Computer Use, browser control, or connectors. Stop and ask me to do click-ops so I know what changed outside the repo; Terraform-managed infra stays code-driven

Java/Maven and frontend style rules load on demand from `.claude/rules/` when you touch the matching files.
