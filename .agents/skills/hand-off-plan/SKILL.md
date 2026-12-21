---
name: hand-off-plan
description: Publish an accepted plan to its canonical GitHub issue and queue it for the overnight agent runner. Slash-invoke only.
argument-hint: <issue ref>
disable-model-invocation: true
---

# Hand off plan

Queue planned work for the internal-agents runner (`infra/agents/README.md`). Plan mode
already holds the accepted plan; this skill publishes it so the unattended runner can read it, then
**stops**.

**You are not implementing here.** Publish, label, report, and end the turn. Do not touch repository
files, create a branch, or start the work — the runner does it on the VM and opens the PR.

Args: `$1` = the issue reference (required). An issue reference is `pumpup#12`, `monorepo#343`, or a bare number (the public `pumpupai/pumpup`). Below, `<repo>` is `pumpupai/pumpup` or `pumpupai/monorepo` and `<n>` is the number. It must be an existing open issue; never
create a fallback issue, as issue creation needs an explicit user request.

## Steps

1. Associate the branch with the issue — the helper requires an open target, rejects a different open
   association, replaces a closed one, and verifies the write. Don't set the config manually.

   ```bash
   uv run .claude/skills/hand-off-plan/scripts/associate-issue.py $1
   ```

2. Publish the plan verbatim — don't rewrite or shorten it. Prefix it with `<!-- plan:accepted -->` on
   its own line, write it to a temp file, then
   `gh issue comment <n> -R <repo> --body-file FILE`. Multiple accepted revisions are valid:
   always add a new marked comment, as the runner and `/close-out` read the latest.
3. Queue it: `gh issue edit <n> -R <repo> --add-label agent`, then move the board item to
   **Ready** so a slot claims it on the next timer.
4. Report the issue, the comment url, and that it is queued. Stop.
