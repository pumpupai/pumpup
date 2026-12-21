"""Read and change the project's scratch pad from Python, through the Pump Up app.

The scratch pad holds project-wide counters, locks and flags as top-level keys. A change is one AtomicPatch, applied
in one atomic write; it is refused while the run waits for a person or for other runs.

Example:

    from pumpup import scratchpad
    pad = scratchpad.get()
    scratchpad.update(scratchpad.AtomicPatch(inc={"runs": 1}, set={"last_region": "east"}))
"""

from typing import Any

from pumpup._rpc import client, types
from pumpup._rpc.types import AtomicPatch, ScratchPadResult

# AtomicPatch and ScratchPadResult are importable from here, but left out of the reference
__all__ = ["get", "update"]


def get() -> dict[str, Any]:
    """The scratch pad's keys and values."""
    return client().scratchPad.get(types.Unit()).scratchPad


def update(patch: AtomicPatch) -> ScratchPadResult:
    """Apply `patch`; `applied` is false when a setOnce key was already set, and nothing changed."""
    return client().scratchPad.patch(patch)
