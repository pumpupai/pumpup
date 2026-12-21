#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["filelock", "sh"]
# ///
"""Allocate and release runtime slots for agent worktrees."""

import argparse
import json
import shutil
from pathlib import Path

import sh
from filelock import FileLock

MANAGED_SLOTS = range(20, 51)
git = sh.git.bake(_tty_out=False)
SOURCE_TREE = Path(
    str(git("rev-parse", "--path-format=absolute", "--git-common-dir")).strip()
).parent
REGISTRY = SOURCE_TREE / ".worktree-slots.json"


def readSlots() -> dict[int, str]:
    """Read the required slot-to-worktree mapping."""
    stored = json.loads(REGISTRY.read_text())
    return {int(slot): worktree for slot, worktree in stored.items()}


def writeSlots(slots: dict[int, str]) -> None:
    """Overwrite the registry after a lifecycle change."""
    REGISTRY.write_text(json.dumps(slots, indent=2, sort_keys=True) + "\n")


def createSlot(worktree: Path) -> int:
    """Reuse this worktree's slot or allocate the first free managed slot."""
    path = str(worktree)
    slots = readSlots()
    existing = next((slot for slot, stored in slots.items() if stored == path), None)
    if existing is not None:
        slot = existing
    else:
        slot = next((slot for slot in MANAGED_SLOTS if slot not in slots), None)
        if slot is None:
            raise SystemExit("no available agent worktree slot")
        slots[slot] = path
        writeSlots(slots)

    # Mise reads this worktree-local value to derive its ports and database name.
    git("config", "extensions.worktreeConfig", "true")
    git("config", "--worktree", "pumpup.slot", str(slot))
    return slot


def teardownSlot(worktree: Path) -> int | None:
    """Release this worktree's slot from the registry."""
    path = str(worktree)
    slots = readSlots()
    slot = next((slot for slot, stored in slots.items() if stored == path), None)
    if slot is not None:
        del slots[slot]
        writeSlots(slots)
    return slot


def copyIncludedFiles(worktree: Path) -> None:
    """Copy the source checkout's worktree-included files without overwriting."""
    include = SOURCE_TREE / ".worktreeinclude"
    output = git(
        "ls-files",
        "--others",
        "--ignored",
        "-z",
        f"--exclude-from={include}",
        _cwd=SOURCE_TREE,
    )
    paths = str(output).split("\0")
    for relative in filter(None, paths):
        source = SOURCE_TREE / relative
        destination = worktree / relative
        if source.is_symlink() or destination.exists() or destination.is_symlink():
            continue
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)


def parseArgs() -> argparse.Namespace:
    """Parse the worktree lifecycle event."""
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("create", "teardown", "copy"))
    return parser.parse_args()


def main() -> None:
    """Apply the requested lifecycle event to the current worktree."""
    args = parseArgs()
    if not REGISTRY.exists():
        raise SystemExit(f"slot registry does not exist: {REGISTRY}")

    # The worktree path is its stable identity across branch changes.
    root = str(git("rev-parse", "--show-toplevel")).strip()
    worktree = Path(root).resolve()

    with FileLock(REGISTRY.with_suffix(".lock")):
        match args.command:
            case "create":
                slot = createSlot(worktree)
                print(slot)
            case "teardown":
                teardownSlot(worktree)
            case "copy":
                copyIncludedFiles(worktree)


if __name__ == "__main__":
    main()
