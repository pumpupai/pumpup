---
name: hand-over-pr
description: Hand a PR (bot-reviewed from board #7 Review Completed, or a teammate's) over for interactive human approval. Slash-invoke only.
argument-hint: <PR#>
disable-model-invocation: true
---

# Hand over PR

Take a PR the internal-agents bot finished reviewing (board #7 **Review Completed** — `infra/agents/README.md`) and load it for an interactive human decision: pull the intent, the delivered change, and the bot's review into this session so you can approve or iterate right here. Checks the PR branch out in this checkout.

Args: `$1` = the PR (optional): `pumpup#5`, `monorepo#323`, or a bare number (the public `pumpupai/pumpup`). Default: the current branch's PR. Below, `<repo>` is the PR's repo, `pumpupai/pumpup` or `pumpupai/monorepo`; a public PR's branch is checked out in the `pumpup/` submodule.

## Steps
1. **Resolve the PR.** If a number is given, use it. Otherwise use the checked-out branch's PR (`gh pr view` with no number resolves it). If you're not on a PR branch, list the `agent`-labelled board #7 items in **Review Completed** (`gh project item-list 7 --owner pumpupai --format json`) and ask me which.
2. **Check out the branch.** Unless the PR came from the current branch, run `gh pr checkout <PR#> -R <repo>`. If git refuses (uncommitted work in the way), stop and tell me.
3. **Resolve the issues.** Read `headRefName` and `closingIssuesReferences` from the PR. With no closing issue (typical for a teammate's PR), use the PR body as the intent and skip to step 4. Treat `branch.<headRefName>.pumpupIssue` as the canonical issue when present and require it to be in that set. With one closing issue, use it as canonical when metadata is absent; with multiple and no metadata, ask which is canonical. Never derive identity from the branch name.
4. **Load the context** (read only):
   - Intent: `gh issue view <N> -R <issue repo> && gh issue view <N> --comments -R <issue repo>` for every closing issue (its repo is in `closingIssuesReferences`) (piped `gh` splits the views: metadata + body, then the comment thread alone — empty means no comments); use the canonical issue's accepted plan as the primary implementation contract.
   - Delivered: `gh pr view <PR#> -R <repo> && gh pr view <PR#> --comments -R <repo>` (body, then the bot's `/code-review` findings posted inline on the PR) and `gh pr diff <PR#> -R <repo>`.
5. **Summarize** for me: what the canonical and related issues (or the PR body) asked, what the diff actually changed, and the bot's review findings — flag any gap between asked and delivered. If the PR has no bot `/code-review` findings, say so and offer to run `/code-review` on the PR.
6. **Hand over.** Present the decision — approve & merge / iterate (right here in this checkout) / reject — and stop. Never merge or push without my go-ahead; on merge, GitHub closes every referenced issue and the board moves them to Done.
