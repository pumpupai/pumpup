"""`python -m pumpup reference` prints the guide and every function's signature of report, tables and scratchpad."""

import pydoc
import sys


def _mk_reference(module: str) -> str:
    """The text help() shows, without its DATA and FILE sections (FILE is this machine's path)."""
    text = pydoc.render_doc(module, renderer=pydoc.plaintext)  # ty: ignore[missing-attribute]
    return text.split("\nDATA\n")[0]


if __name__ == "__main__":
    if sys.argv[1:] != ["reference"]:
        sys.exit("usage: python -m pumpup reference")
    modules = ["pumpup.report", "pumpup.tables", "pumpup.scratchpad"]
    sys.stdout.write("\n".join(_mk_reference(m) for m in modules))
