#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["sh"]
# ///
"""Associate the current branch with its canonical open GitHub issue."""

import argparse

import sh

REPOS = {"pumpup": "pumpupai/pumpup", "monorepo": "pumpupai/monorepo"}
git = sh.git.bake(_tty_out=False)
gh = sh.gh.bake(_tty_out=False)


def mkRef(arg: str) -> str:
    """The stored form `<owner>/<repo>#<n>` of `pumpup#12`, `monorepo#343`, or a bare number (the public repo)."""
    repo, _, num = arg.rpartition("#")
    return f"{REPOS[repo or 'pumpup']}#{int(num)}"


def issueState(ref: str) -> str:
    """Return GitHub's OPEN or CLOSED state for an issue, given its stored form."""
    repo, _, num = ref.partition("#")
    state = gh("issue", "view", num, "-R", repo, "--json", "state", "--jq", ".state")
    return str(state).strip()


def parseArgs() -> argparse.Namespace:
    """Parse the issue to associate with the current branch."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "issue", help="pumpup#12, monorepo#343, or a bare number (the public repo)"
    )
    return parser.parse_args()


def main() -> None:
    """Guard, store, and verify the branch's issue association."""
    issue = mkRef(parseArgs().issue)
    if issueState(issue) != "OPEN":
        raise SystemExit(f"issue {issue} is not open")

    branch = str(git("branch", "--show-current")).strip()
    if not branch:
        raise SystemExit("cannot associate an issue with detached HEAD")

    key = f"branch.{branch}.pumpupIssue"
    existing = str(git("config", "--get", key, _ok_code=[0, 1])).strip()
    if existing and existing != issue and issueState(existing) == "OPEN":
        raise SystemExit(f"{branch} is already associated with open issue {existing}")

    git("config", key, issue)
    configured = str(git("config", "--get", key)).strip()
    if configured != issue:
        raise SystemExit(f"failed to associate {branch} with issue {issue}")
    print(f"{branch} -> {issue}")


if __name__ == "__main__":
    main()
