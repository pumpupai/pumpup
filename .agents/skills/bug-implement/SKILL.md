---
name: bug-implement
description: Fix a bug from a GitHub Bug issue (usually filed by /bug-report) with the invoker — agree on the cause, design the fix, build it through review checkpoints. A reduced /draft-plan for ad-hoc fixes. Slash-invoke only.
argument-hint: <issue ref>
disable-model-invocation: true
---

# Bug implement

Fix one bug with the invoker. No Plan mode and no plan file: the issue holds the analysis, and the fix is usually one checkpoint. Every step ends with a stop; go to the next step only on an explicit go.

## 1. Understand

1. Require an issue reference: `$1`. An issue reference is `pumpup#12`, `monorepo#343`, or a bare number (the public `pumpupai/pumpup`). Below, `<repo>` is `pumpupai/pumpup` or `pumpupai/monorepo` and `<n>` is the number. Pull it with `gh issue view <n> -R <repo> && gh issue view <n> --comments -R <repo>` (an empty second view = no comments).
2. Read the rules for each side the fix touches, before any search or edit: `backend/CLAUDE.md` and `.claude/rules/java.md`, or `frontend/CLAUDE.md` and `.claude/rules/frontend.md`. Read the `tech-docs/current/<subsystem>.md` for the surface, and check `known-issues.md` and `known-bugs.md` for a related row.
3. Check the root cause in the issue against the current code (`file:line`, and `git log` since the issue was filed). The code may have changed, or a fix may already be on `main`.
4. Do a new prod investigation only when the issue's evidence is weak or does not agree with the code. Then use the sources and method of the private `bug-report` skill (step 2, in the private repo), read-only. If a source is blocked, stop and tell the invoker the fix command.
5. Tell the invoker in plain English: what happens, the cause with evidence, what changed since the issue was filed, and anything still unproven. Ask about each product decision the fix needs (user-facing behaviour, messages, fields). **Stop.**

## 2. Design

Show the fix as code: the changed signatures and types, the control flow, and a sketch of the main hunk. Give its regression test (the behaviour it pins, and which test class it goes in). Use test-first only when seeing the test fail makes the bug clearer. Give the smallest fix. If a cleaner type or signature is the correct fix, say so here.

If the fix is too large for one review, split it into two checkpoints with checklist tasks. If it needs more than that, or a design change, recommend `/draft-plan $1` instead. **Stop for go.**

## 3. Build

1. Write the code and the test. No compile and no test run. **Stop for review.**
2. Answer review feedback before you change the code. Wait for go.
3. On go: compile, then run only the affected tests. Report the result and stop.
4. On go: `/close-out $1`. It removes a fixed `known-issues.md` or `known-bugs.md` row and updates `current/` if behaviour changed.
5. Commit only when the invoker says so, with `Closes <repo>#<n>` in the body. Never close the issue by hand.
