---
name: semantic-rebase
description: Rebase one branch onto another, resolving each conflict by semantic merge (union of both sides' intent) and asking before any non-obvious resolution. Slash-invoke only.
argument-hint: <onto-branch> [branch-to-rewrite] [hints]
disable-model-invocation: true
allowed-tools: Bash(git:*), Read, Edit, AskUserQuestion
---

# Semantic rebase

Raw arguments: $ARGUMENTS

Parse that raw string yourself — never use `$1`-style positional slots in this file (verified
2026-06: the harness 0-indexes them sh-style, so `$1` returns the SECOND token and the first is
silently lost):
- **1st token = `<onto>`** — the new base. **Never modified**; its history is byte-for-byte
  unchanged afterward.
- **2nd token = `<branch>`**, only if `git rev-parse --verify --quiet <token>` confirms it's a
  real ref — the branch being **rebased, i.e. rewritten**: its unique commits are replayed on
  top of `<onto>` and its label moves to the new copies. It is both the source of the replayed
  commits AND the only branch that changes. Not a ref / absent → use the current branch.
- **Everything after the consumed tokens** = hints / context regarding the merge.

Rebase `<branch>` onto `<onto>`, replaying only its unique commits and
resolving each conflict by **combining both sides' intent** — not picking a side. Auto-resolve
clear conflicts; **ask me** when a resolution is non-obvious.

## Rules (non-negotiable)
- **Never delete, move, or overwrite a working-tree file to unblock the rebase** — no `rm`, `mv`,
  `git clean`, `git checkout -- <path>`, `git restore`, `git rm`, or `>` redirects. Applies to
  tracked, untracked, AND gitignored files alike. Approve-edits permission mode does NOT gate shell
  commands, so an `rm` issued via Bash runs unprompted — you are the only safeguard. If any path is
  in the way, STOP and ask.
- Verifying a file matches a commit's blob is **NOT** permission to delete it. Identical-to-history
  ≠ safe-to-remove: it may be intentionally-kept WIP, and you can't see edits made since the last
  commit. Recoverability is not a license to destroy.
- Never `git stash`, `git rebase --abort`, or `git rebase --skip` without asking.
- Never `git commit` / `push` / force-push. If the rebased branch was already pushed, print the
  exact `git push --force-with-lease <remote> <branch>` command for me to run — don't run it.
- Read the actual error first. **Only a content conflict (`CONFLICT (content)` with `<<<<<<<`
  markers) is yours to resolve.** Any other failure — "untracked working tree files would be
  overwritten", "would be overwritten by merge", permission denied, index/lock, hook rejection —
  STOP and report. Never work around it.
- Better to finish the rebase in entirety and verify at the end, rather than ensuring that you have correct code after rebasing each single commit, i.e. compiles.
- Both branchs could have edited the semantic meaning an API in ways that affect one another, your job is to determine that and modify as needed to ensure that the resulting code works correctly after.
- Ask questions if unsure, esp both branches have taken different approaches on the same subsystem, etc.
- Using the git commit messages for extra context and intent, along with reading the github issue(s) if work is in response to an issue

## 1. Pre-flight — inspect, don't mutate
- If no onto-branch was given, ask which branch to rebase onto.
- `git worktree list` — if `<branch>` is checked out in a different worktree, STOP: git refuses
  to rebase a branch checked out elsewhere, and you must not operate on another worktree from
  this session (no `git -C <other-worktree>`). Report it and tell me to run the skill from a
  session in that worktree.
- If the working tree where the rebase will run is dirty (`git status --porcelain` non-empty),
  stop and report — I'll commit or clean first; you must not stash it off-disk.
- Print the topology + plan:
  - `git log --oneline --graph --decorate <onto> <branch> -25`
  - `git merge-base <onto> <branch>`, plus both tips (`git rev-parse`)
  - commits that will replay: `git log --oneline <merge-base>..<branch>`
  - does `origin/<branch>` exist? → force-push needed afterward
- **Confirm direction before mutating — every run, no exceptions** (AskUserQuestion): "Rewriting
  `<branch>` (N commits) on top of `<onto>` — `<onto>` stays untouched; force-push needed:
  yes/no. Proceed?" Flag anything odd alongside (already up to date, unrelated histories, dirty
  tree). Run the rebase only on explicit approval.

## 2. Run the rebase
Run with the merge base visible — that's what makes semantic merges reliable:

    git -c merge.conflictStyle=zdiff3 rebase <onto> <branch>

Edge case: if `<branch>` was previously rebased onto an *old* position of `<onto>` and plain
rebase misreplays commits, use `--onto`:
`git -c merge.conflictStyle=zdiff3 rebase --onto <onto> <old-base> <branch>` — confirm `<old-base>` with me first.

## 3. On each conflict
- List unmerged files: `git diff --name-only --diff-filter=U`.
- Read every conflict region. zdiff3 shows three sides:
  - `<<<<<<< HEAD` … `|||||||` = **ours** (the rebased-onto, accumulated state)
  - `|||||||` … `=======` = **base** (common ancestor)
  - `=======` … `>>>>>>>` = **theirs** (the commit being replayed)
- Diff each side against base to see what each side actually *changed*, then:
  - **Auto-resolve** when the two sides changed independent things, or the same thing compatibly —
    produce the **union of intents** (e.g. one side renamed a path, the other added a line → keep
    both; one side reworded a doc bullet, the other added a sibling bullet → keep both).
  - **Ask me** when: both sides changed the *same* logic incompatibly, intent is ambiguous, the
    hunk is large or risky, it's a delete-vs-edit or rename-vs-edit, or a wrong guess could drop
    work or introduce a bug. Show base / ours / theirs and your proposed resolution.
- Edit the file to the merged result (remove all markers), then stage: `git add <file>`.
- When every file for this step is staged, continue non-interactively (this preserves the original
  commit message): `git -c core.editor=true rebase --continue`.
- Repeat until the rebase reports success.

## 3b. Non-conflict blockers — STOP, never work around
If the rebase aborts with **"The following untracked working tree files would be overwritten by
merge"** (or similar), this is NOT a content conflict — do not `rm`/`mv`/`restore` anything.
- It usually means a replayed commit *untracks a dir while keeping it on disk* (`.gitignore` +
  `git rm --cached`). The rebase reverts that ignore, so the kept-on-disk files surface as untracked
  and collide with a commit that adds the same path. **Those are my files, deliberately kept.**
- Replaying the deletion commit will also wipe the *entire tracked dir* from disk, not just the one
  file the error names.
- Report the blocking path(s) and ask how I want to proceed. Resume only on my explicit say-so.

## 4. Verify & report
- No markers left: `git grep -nE '^(<<<<<<<|>>>>>>>)'` (expect none).
- Show the result: `git log --oneline --graph --decorate <onto> <branch> -15`; confirm
  `git merge-base <onto> <branch>` now equals `<onto>`'s tip.
- Summarize concisely: commits replayed, each conflicted file + how it was resolved, the
  force-push command if the branch was pushed, and any project sanity check worth running before
  relying on the result.
