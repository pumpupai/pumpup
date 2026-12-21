---
name: close-out
description: Reconcile finished work against its canonical issue and land the resulting tech-docs/current updates, so they commit alongside the change. Use after implementation and verification, before the commit and code review.
argument-hint: [issue ref]
---

# Close out

Close out what shipped, not merely what the plan intended.

## Resolve the issue

Args: `$1` = the issue reference (optional). An issue reference is `pumpup#12`, `monorepo#343`, or a bare number (the public `pumpupai/pumpup`). Below, `<repo>` is `pumpupai/pumpup` or `pumpupai/monorepo` and `<n>` is the number. Resolve the singular canonical issue from:

1. An issue reference in the invocation prompt.
2. `branch.<current-branch>.pumpupIssue` from local Git config (`<owner>/<repo>#<n>`).
3. The current branch PR's sole native `closingIssuesReferences` entry, when it has exactly one.

Verify every candidate with `gh issue view <n> -R <repo>` **before trusting it**, and reconcile:

- **Branch metadata naming a CLOSED issue is stale, not a conflict.** Only `/hand-off-plan` writes it,
  so a long-lived branch can still be carrying an older handoff's issue. Prefer the explicit issue,
  say the metadata was stale, and clear it in step 9.
- **Two different OPEN issues is a real conflict** — stop and ask which is canonical.
- Local plan-mode work has no metadata at all. Its plan file is `tech-docs/plans/<issue#>-<slug>.md`,
  so an explicit issue should match one; if it doesn't, say so before continuing.
- A PR may have one or more closing references; when the canonical issue is known, require it to be a
  member of that set. Multiple references and no canonical issue → ask.

Never derive issue identity from a branch name. Ad-hoc work may have no issue at all — then close out
from the diff alone.

## Where this sits

Close-out runs on **finished but uncommitted** work, so its `tech-docs/current/` updates land in the
same commit as the change they describe. Both paths end at the commit; what follows differs:

```
local:   implement + checkpoints → verify → /close-out → commit → /code-review → fix-ups → push
runner:  implement → verify → /close-out → commit → (harness pushes, opens the PR, runs review)
```

The `Closes <repo>#<n>` trailer this skill hands back is what closes the issue — on push locally, on PR merge
for runner work. **This skill does not close the issue, commit, or push.** Closing before review would
sign off work nobody has reviewed, and the commit is what should carry the reference.

## Steps

1. Read the canonical issue body and, if the work was handed to the runner, its latest comment containing `<!-- plan:accepted -->`. If a PR exists, also read every other closing issue as related scope. Local plan-mode work has its plan in the plan file instead.
2. Compare the accepted plan and all related issue requirements with the actual diff and recent commits. Account for intentional divergence.
3. Update `tech-docs/current/` with the behavior that now exists, including remaining stubs or breakage. Keep it concise and high-level: structure, decisions and their reasons, and the gotchas the code does not record. Do not write test lists, "verified live" lines, config keys with their values, or a step-by-step copy of the code; cut a paragraph before you add one. Edit the existing doc: a sub-feature is a section of its parent's doc, and a new file in `current/` needs Mandeep's OK. Each fact has one home; other docs link to it, never retell it. Describe the current state — a removal belongs in `history.md`, not as narration in the subsystem's own record. If the change adds or alters a handled webhook event, a plan entitlement, a cap, or a PostHog event, update the matching `tech-docs/reference/` table too.
4. For a user-visible change, update the matching `docs/` page (the page-to-code table in its `README.md`). Add a changelog entry in `docs/changelog/` only for a big change, such as a new feature or a major improvement; never for a small fix or tweak, and never in runner work. Run `mise run //public-docs:new <file>` for each new file. Internal-only work skips this step.
5. Append a `known-issues.md` row for every edge case or breakage the work knowingly skipped (trigger, impact, fix when it bites, issue); drop rows the work fixed. The subsystem doc carries only a pointer. A row that describes a security weak point, cloud infra or the Control Plane does not go in this file: name it in the report, for the private record. `known-bugs.md` is private too; name a row it needs or one the work fixed.
6. List every workaround in the diff for upstream behaviour (an override, subclass, or local fix for a library gap). Each needs a draft in `tech-docs/draft-issues/` plus its `README.md` row; write any that are missing. Do not file them.
7. For any subsystem the work removed outright, name it in the report for the private `history.md` — description, date, and where any parked remnant lives.
8. Post a divergence comment on the issue when the delivered outcome materially diverged from what it asked for. Comment only; do not close.
9. Clear `branch.<name>.pumpupIssue` **only when it named a stale (closed, unrelated) issue** — a leftover value is what misidentifies the *next* work on this branch. Leave a correct association alone: `hand-over-pr`, `plan-reviewer` and the runner's PR-match guard all read it, and for runner work the PR and review still come after this.
10. Report the reconciliation result, the records updated, the upstream drafts written, the divergence summary for the commit body, and the exact trailer — `Closes <repo>#<n>` — then stop. The commit is the caller's next step, and review runs on that commit, never on the working tree.

Do not delete an existing `tech-docs/plans/` file during close-out; legacy plan files remain until their normal post-review cleanup.

## Style

- Be short, to the point. Not lots of verbiage.
- Don't copy half of the code in here, focus on architectural flows and structure.
  - You can reference the code / look at it as needed later
- We don't want paragraphs per point
