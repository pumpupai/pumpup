---
name: draft-plan
description: Draft a Plan-mode execution proposal from a GitHub roadmap issue and its discussion. Slash-invoke only.
argument-hint: <issue ref>
disable-model-invocation: true
---

# Draft plan

Turn one roadmap issue from board #7 (on `pumpupai/pumpup` or `pumpupai/monorepo`) into the proposal shown in Plan mode.

## Steps

1. Require an issue reference: `$1`. An issue reference is `pumpup#12`, `monorepo#343`, or a bare number (the public `pumpupai/pumpup`). Below, `<repo>` is `pumpupai/pumpup` or `pumpupai/monorepo` and `<n>` is the number.
2. Pull it with `gh issue view <n> -R <repo> && gh issue view <n> --comments -R <repo>` (piped `gh` splits the views: first is metadata + body, second is the comment thread alone — empty means no comments). Read its body, comments, type, area labels, relationships, and blocking links.
3. Read the relevant `tech-docs/current/` records and linked official documentation before source. Use the browser for HTML and `curl` only for an exact hosted Markdown/raw URL supplied by the user or docs. Inspect source only for a named gap the documentation does not answer.
4. Read each affected subproject's instructions, then explore repository-owned source directly. For external Java libraries, use JetBrains MCP first—especially attached library source—and use upstream source only if the IDE source is unavailable. Do not spelunk arbitrary GitHub files or local Maven artifacts.
5. Find and reuse existing implementations, services, DTOs, adapters, and normal framework test facilities before proposing new abstractions or harnesses.
6. Resolve ambiguities with the user before proposing the plan. Stop and ask before a significant architectural change or workaround; do not hedge unresolved choices into the proposal.
7. Produce one buildable conversational Plan-mode proposal divided into logical checkpoints. Under every checkpoint, provide explicit checklist-style semantic tasks covering implementation and focused verification, followed by one review pause where the user can edit, review, and stage the group. Never prescribe a pause after each file.
   - Open the plan with a first task to read the canonical issue: `gh issue view <n> -R <repo> && gh issue view <n> --comments -R <repo>`. Implementation often starts in a fresh context holding only the plan, and the plan is a summary — the issue body and its discussion carry scope and constraints the plan doesn't repeat.
   - The same first task reads the rules for each side the plan edits, before any edit by any tool (a script included): `.claude/rules/java.md` and `backend/CLAUDE.md` for backend work, `.claude/rules/frontend.md` and `frontend/CLAUDE.md` for frontend work.
8. Keep verification proportional to the change. Prefer ordinary framework tests and test while building; use test-first development only when observing the failure materially clarifies behaviour or guards a regression. Do not propose speculative clients, large ad-hoc test harnesses, or duplicated framework coverage.
9. End with explicit final-handoff tasks in this order: the full required suite, `/close-out` (which lands the `tech-docs/current/` updates), then the commit carrying `Closes <repo>#<n>`. Docs land in the same commit as the change, and the issue closes off that trailer — never by hand. Stop the plan there: what follows is path-specific and not the plan's to prescribe. Locally the user runs `/code-review` on that commit and pushes; on the runner the harness pushes, opens the PR and runs its own review stage, so a plan must not tell an unattended agent to push or self-review.

When implementation begins, preserve the accepted checklist and its statuses. If ad-hoc work appears, append tasks or edit only the affected entries; never replace the plan with a shorter temporary list.

Works **inside plan mode**: write the proposal using the active harness's default plan convention (e.g. Claude Code's `plansDirectory` or Antigravity's plan artifact) and let plan-mode approval take over. Never create a second file, and do not publish to the issue; `/hand-off-plan <issue#>` does that, and only when queueing the work for the overnight runner. If the issue is larger than one buildable plan, stop and recommend splitting it into sub-issues.
