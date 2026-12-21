#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.13"
# dependencies = ["httpx", "markdown-it-py"]
# ///
"""Builds `src/main/resources/skills/catalog.json` from the awesome-company-skills README's skill tables.

Run again by hand when the list changes: `uv run backend/scripts/skills-catalog.py`.
"""

import json
import re
from dataclasses import asdict, dataclass
from functools import cache
from pathlib import Path

import httpx
from markdown_it import MarkdownIt
from markdown_it.token import Token

README_URL = (
    "https://raw.githubusercontent.com/pumpupai/awesome-company-skills/main/README.md"
)
OUT = Path(__file__).parent.parent / "src/main/resources/skills/catalog.json"
SKILL_TABLE = ["Skill", "Description", "Author"]
TREE_URL = re.compile(
    r"^https://github\.com/(?P<owner>[^/]+)/(?P<repo>[^/]+)/tree/[^/]+/(?P<path>.+?)/?$"
)
# A skill in a repo whose zip is over 10 MB is left out: the backend downloads the whole zip into memory.
MAX_ZIP_BYTES = 10 * 1024 * 1024
# The Lucide icon for each team heading; a new heading stops the script until it has one.
TEAM_ICONS = {
    "Marketing": "megaphone",
    "Sales": "handshake",
    "Product": "package",
    "Customer Success and Support": "life-buoy",
    "Leadership": "compass",
    "Fundraising": "piggy-bank",
    "Operations": "cog",
    "People and HR": "users",
    "Legal": "scale",
    "Finance": "landmark",
}


@dataclass(frozen=True)
class GitHubLocation:
    owner: str
    repo: str
    path: str


@dataclass(frozen=True)
class CatalogEntry:
    key: str
    name: str
    author: str
    summary: str
    tags: list[str]
    team: str
    icon: str
    location: GitHubLocation


def main() -> None:
    readme = httpx.get(README_URL, follow_redirects=True).raise_for_status().text
    tokens = MarkdownIt("commonmark").enable("table").parse(readme)
    entries = mk_entries(tokens)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(
        json.dumps([asdict(e) for e in entries], indent=2, ensure_ascii=False) + "\n"
    )
    print(f"Wrote {len(entries)} skills to {OUT}")


def mk_entries(tokens: list[Token]) -> list[CatalogEntry]:
    """One entry per skill table row that links a GitHub folder; the h2 above the table is its team."""
    entries, keys, team, in_skill_table = [], set(), "", False
    for i, token in enumerate(tokens):
        if token.type == "heading_open" and token.tag == "h2":
            team = tokens[i + 1].content
        if token.type != "tr_open":
            continue
        cells = read_cells(tokens, i)
        if tokens[i + 1].type == "th_open":
            in_skill_table = [c.content for c in cells] == SKILL_TABLE
            continue
        if not in_skill_table:
            continue
        name, summary, author = cells
        url = read_href(name)
        match = TREE_URL.match(url)
        if match is None:
            print(f"skip (not a GitHub folder): {read_text(name)} {url}")
            continue
        location = GitHubLocation(**match.groupdict())
        if is_too_large(location.owner, location.repo):
            print(f"skip (repo over 10 MB): {read_text(name)} {url}")
            continue
        key = mk_key(location, keys)
        keys.add(key)
        entries.append(
            CatalogEntry(
                key,
                read_text(name),
                read_text(author),
                summary.content,
                [team.lower()],
                team,
                TEAM_ICONS[team],
                location,
            )
        )
    return entries


@cache
def is_too_large(owner: str, repo: str) -> bool:
    """Whether the repo's zip at HEAD is over `MAX_ZIP_BYTES`; stops reading once past it."""
    size = 0
    url = f"https://codeload.github.com/{owner}/{repo}/zip/HEAD"
    with httpx.stream("GET", url, follow_redirects=True) as resp:
        resp.raise_for_status()
        for chunk in resp.iter_bytes():
            size += len(chunk)
            if size > MAX_ZIP_BYTES:
                return True
    return False


def read_cells(tokens: list[Token], tr_index: int) -> list[Token]:
    """The inline token of each cell in the row starting at `tr_index`."""
    end = next(j for j in range(tr_index, len(tokens)) if tokens[j].type == "tr_close")
    return [
        tokens[j + 1]
        for j in range(tr_index, end)
        if tokens[j].type in ("th_open", "td_open")
    ]


def read_href(cell: Token) -> str:
    return next(
        str(c.attrGet("href")) for c in cell.children or [] if c.type == "link_open"
    )


def read_text(cell: Token) -> str:
    return "".join(c.content for c in cell.children or [] if c.type == "text")


def mk_key(location: GitHubLocation, taken: set[str]) -> str:
    """The folder name; a clash gets `-<owner>` appended."""
    folder = location.path.rsplit("/", 1)[-1]
    if folder not in taken:
        return folder
    suffixed = f"{folder}-{location.owner.lower()}"
    print(f"rename (key clash): {folder} -> {suffixed}")
    return suffixed


if __name__ == "__main__":
    main()
