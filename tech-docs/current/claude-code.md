# Claude Code workflow

Current-state record of the repository's coding-agent integration. The workflow itself — plan lifecycle, roadmap, rules — is in the root `CLAUDE.md`; this file records how the setup is wired.

> Named `claude-code.md`, not `claude.md`: on a case-insensitive filesystem the latter resolves as `CLAUDE.md` and Claude Code loads it as a nested instruction file, which this isn't.

## Layout

`CLAUDE.md` at the root and in each subproject carries the durable instructions; a nested one loads lazily, on first touch of a file in its directory. Everything else lives under `.claude/`: `settings.json`, `skills/`, `agents/`, `rules/`, `statusline-command.sh`. MCP servers (Clerk, Context7, Knock) are declared in `.mcp.json` and auto-approved by `enableAllProjectMcpServers`.

Style guidance is path-scoped in `.claude/rules/` and loads only when a matching file is touched, which keeps the always-on instruction set small: `java.md` (`backend/**/*.java`, poms) and `frontend.md` (`frontend/**/*.{ts,tsx,css}`).

## Issue identity

Issue-backed planned work stores its singular canonical identity as `branch.<name>.pumpupIssue` in local Git config. `/hand-off-plan` uses its bundled `associate-issue.py` helper to require an open target, reject overwriting another open association, replace a closed one, and verify the write. `/close-out` unsets it when it finds a **stale** one — only handoff writes it, so without that a closed issue's value outlives its work and misidentifies whatever the branch does next. A correct association survives close-out: `hand-over-pr`, `plan-reviewer` and `agent-runner.py`'s PR-match guard all read it, and on the runner path the PR and review follow close-out.

Consumers verify the issue's state before trusting the metadata: pointing at a **closed** issue means stale, not conflicting, so an explicit issue wins. Two different **open** issues is a real conflict and needs the user. Local plan-mode work never writes metadata at all — its identity is the plan filename, `tech-docs/plans/<issue#>-<slug>.md`.

A PR's native `closingIssuesReferences` is the portable non-empty set of canonical plus related issues. The canonical metadata must be a member of that set; a sole reference can infer missing metadata, while multiple references without it require a user choice. Review and handoff load every issue's requirements and use the canonical issue's latest accepted plan as primary. **Consumers never derive issue identity from the branch name.**

The latest issue comment prefixed `<!-- plan:accepted -->` is the canonical accepted plan the overnight runner reads.

## Worktrees

Claude Code creates worktrees under `.claude/worktrees/` (gitignored) and reads `.worktreeinclude` itself. It can't know the runtime slot, so a `SessionStart` hook scoped to that directory allocates one with `worktree-slot.py create`; `mise run //:worktree:setup` installs the toolchain afterwards (`build.md`).

The hook is scoped by path because `git worktree add` copies the source checkout's `config.worktree`, so a new worktree is born carrying main's slot — a session elsewhere must not re-run allocation. `WorktreeCreate` isn't used: it would replace worktree creation, and native `.worktreeinclude` handling with it.

## Local configuration

`permissions` denies reads of `.env` files, secrets, and service-account keys outright, and asks before `old/`, `ignored/`, `obsolete/`; `defaultMode` is `acceptEdits`. The status line shows path, branch, slot + backend port, model, and context use. `enabledPlugins` + `extraKnownMarketplaces` pull the official plugin set plus the Terraform skill.
