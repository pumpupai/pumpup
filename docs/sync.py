#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.12"
# dependencies = ["httpx", "markdown-it-py", "pyyaml"]
# ///
"""Sync docs pages and changelog entries to Featurebase."""

import argparse
import base64
import json
import mimetypes
import os
import re
import sys
from dataclasses import dataclass
from enum import Enum
from pathlib import Path

import httpx
import yaml
from markdown_it import MarkdownIt

DOCS = Path(__file__).resolve().parent
API = "https://do.featurebase.app"
API_VERSION = "2026-08-19.orbit"
FRONT_MATTER = re.compile(r"\A---\n(.*?)\n---\n", re.DOTALL)
DOC_LINK = re.compile(r"\]\((?!https?:)([^)#\s]+\.md)(#[^)\s]*)?\)")
IMAGE = re.compile(r"!\[([^\]]*)\]\((?!https?:|data:)([^)\s]+)\)")
# Featurebase's own markdown converter adds an empty paragraph for every blank line
MARKDOWN = MarkdownIt("commonmark").enable(["table", "strikethrough"])


class Kind(Enum):
    """Where a file syncs to: a help center article or a changelog entry."""

    ARTICLE = "/v2/help_center/articles"
    CHANGELOG = "/v2/changelogs"

    @staticmethod
    def of(rel: Path) -> "Kind":
        """Files under `changelog/` are changelog entries; every other page is an article."""
        return Kind.CHANGELOG if rel.parts[0] == "changelog" else Kind.ARTICLE


@dataclass(frozen=True)
class Config:
    """`featurebase.yml`: the help center, and the collection each docs folder syncs to."""

    help_center: str
    collections: dict[str, str]

    @staticmethod
    def load() -> "Config":
        raw = yaml.safe_load((DOCS / "featurebase.yml").read_text())
        return Config(raw["help_center"], raw["collections"])


@dataclass(frozen=True)
class Page:
    """One markdown file, split into front matter and body; `rel` is relative to `docs/`."""

    rel: Path
    kind: Kind
    meta: dict
    body: str

    @staticmethod
    def load(rel: Path, text: str) -> "Page":
        m = FRONT_MATTER.match(text)
        return Page(
            rel, Kind.of(rel), yaml.safe_load(m.group(1)), text[m.end() :].lstrip("\n")
        )

    @property
    def id(self) -> str | None:
        return self.meta.get("featurebase_id")

    def shell(self, cfg: Config) -> dict:
        """The create body for `new`: just enough for Featurebase to accept a draft."""
        match self.kind:
            case Kind.ARTICLE:
                return {
                    "title": self.meta["title"],
                    "parentId": cfg.collections[self.rel.parts[0]],
                    "state": "draft",
                }
            case Kind.CHANGELOG:
                return {
                    "title": self.meta["title"],
                    "markdownContent": self.meta["title"],
                    "state": "draft",
                }

    def payload(self, cfg: Config, urls: dict[Path, str], live: bool) -> dict:
        """The create/PATCH body; `live` publishes an article, while changelogs always stay drafts."""
        body = self.inline_images(self.resolve_links(urls))
        match self.kind:
            case Kind.ARTICLE:
                return {
                    "title": self.meta["title"],
                    "description": self.meta["description"],
                    "body": MARKDOWN.render(body),
                    "formatter": "default",
                    "parentId": cfg.collections[self.rel.parts[0]],
                    "state": "live" if live else "draft",
                }
            case Kind.CHANGELOG:
                return {
                    "title": self.meta["title"],
                    "htmlContent": MARKDOWN.render(body),
                    "categories": self.meta["categories"],
                    "date": str(self.meta["date"]),
                }

    def resolve_links(self, urls: dict[Path, str]) -> str:
        """Relative `.md` links become the target article's URL."""

        def to_url(m: re.Match) -> str:
            target = Path(os.path.normpath(self.rel.parent / m.group(1)))
            return f"]({urls[target]}{m.group(2) or ''})"

        return DOC_LINK.sub(to_url, self.body)

    def inline_images(self, body: str) -> str:
        """Relative images become base64 data URIs; Featurebase re-hosts them."""

        def to_data_uri(m: re.Match) -> str:
            path = DOCS / self.rel.parent / m.group(2)
            mime = mimetypes.guess_type(path)[0]
            data = base64.b64encode(path.read_bytes()).decode()
            return f"![{m.group(1)}](data:{mime};base64,{data})"

        return IMAGE.sub(to_data_uri, body)


class Featurebase:
    """The few Featurebase API calls the sync needs; `dry_run` prints writes instead of sending them."""

    def __init__(self, dry_run: bool):
        self.dry_run = dry_run
        self.http = httpx.Client(
            base_url=API,
            timeout=60,
            headers={
                "Authorization": f"Bearer {os.environ['FEATUREBASE_API_KEY']}",
                "Featurebase-Version": API_VERSION,
            },
        )

    def articles(self) -> list[dict]:
        """Every article in the help center, live and draft."""
        found, cursor = [], None
        while True:
            params = {"state": "all", "limit": 100} | (
                {"cursor": cursor} if cursor else {}
            )
            page = self.call("GET", Kind.ARTICLE.value, params=params)
            found += page["data"]
            cursor = page["nextCursor"]
            if not cursor:
                return found

    def write(self, method: str, path: str, body: dict | None = None) -> dict:
        if self.dry_run:
            print(f"{method} {path}\n{json.dumps(body, indent=2)}\n")
            return {}
        return self.call(method, path, json=body)

    def call(self, method: str, path: str, **kwargs) -> dict:
        resp = self.http.request(method, path, **kwargs)
        resp.raise_for_status()
        return resp.json()


def mk_urls(articles: list[dict], pages: list[Page]) -> dict[Path, str]:
    """Docs path to public URL (the custom domain's when set), for every article page that has an id."""
    by_id = {a["id"]: a.get("externalUrl") or a["featurebaseUrl"] for a in articles}
    return {p.rel: by_id[p.id] for p in pages if p.kind is Kind.ARTICLE and p.id}


def read_all() -> list[Page]:
    """Every page and changelog entry in the working tree."""
    files = [f for f in DOCS.rglob("*.md") if f.name != "README.md"]
    return [Page.load(f.relative_to(DOCS), f.read_text()) for f in sorted(files)]


def cmd_new(file: str) -> None:
    """Creates the file's page as an empty draft and writes the new `featurebase_id` into its front matter."""
    path = Path(file).resolve()
    text = path.read_text()
    page = Page.load(path.relative_to(DOCS), text)
    if page.id:
        sys.exit(f"{page.rel} already has featurebase_id {page.id}")

    # create an empty draft; the sync on deploy fills the body, once every linked page has an id
    fb = Featurebase(dry_run=False)
    created = fb.write("POST", page.kind.value, page.shell(Config.load()))

    # add the id as the last front matter line
    end = FRONT_MATTER.match(text).end() - len("---\n")
    path.write_text(f'{text[:end]}featurebase_id: "{created["id"]}"\n{text[end:]}')
    print(f"{page.rel}: created draft {created['id']}")


def cmd_sync(dry_run: bool) -> None:
    """Pushes every page to Featurebase and deletes the live articles that no longer have a file."""
    fb = Featurebase(dry_run)
    pages = read_all()
    articles = fb.articles()

    # update every page; a page without an id fails the run once the rest are done
    cfg = Config.load()
    urls = mk_urls(articles, pages)
    missing = []
    for page in pages:
        if not page.id:
            missing.append(page.rel)
            continue
        fb.write(
            "PATCH", f"{page.kind.value}/{page.id}", page.payload(cfg, urls, live=True)
        )
        print(f"{page.rel}: synced {page.id}")

    # drafts stay: `new` creates one before its file reaches deploy/k8s-prod
    ids = {p.id for p in pages}
    for a in articles:
        if a["state"] == "live" and a["id"] not in ids:
            fb.write("DELETE", f"{Kind.ARTICLE.value}/{a['id']}")
            print(f"deleted article {a['id']} ({a['title']})")

    if missing:
        sys.exit(
            "No featurebase_id (run `mise run //docs:new <file>`): "
            + ", ".join(map(str, missing))
        )


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)
    new = sub.add_parser(
        "new", help="create a page or changelog entry as a draft and record its id"
    )
    new.add_argument("file")
    sync = sub.add_parser("sync", help="push every page to Featurebase")
    sync.add_argument("--dry-run", action="store_true")
    return parser.parse_args()


if __name__ == "__main__":
    args = parse_args()
    match args.cmd:
        case "new":
            cmd_new(args.file)
        case "sync":
            cmd_sync(args.dry_run)
