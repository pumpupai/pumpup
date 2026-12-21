"""Build a Pump Up report: a JSON block tree plus its files (one Parquet file per dataset, and images). Datapane-inspired.

Build blocks with the functions below, then `save(name, *blocks)` writes `out/reports/<name>.json`,
`out/data/<dataset>.parquet` and `out/media/<file>`, and stores the report and its files on the run: in its output
files (area="OUTPUT") or working files (area="WORKING"), and with publish=True on the project's Results page too.

- Data is a polars DataFrame (pl.from_pandas for pandas). A chart is an Altair chart built on one DataFrame, set on
  the top-level chart (layers share it); the rows are saved as Parquet, never inside the report.
- Every block takes `id=` (unique in the report) and an optional `title=`. `select` makes tabs: each child needs a title.
- A dataset's name is the block id unless you pass `dataset=`; reuse one name to share one DataFrame between blocks.
- Dataset and image names become file names on the run: keep them distinct across all the reports of a run.
- Keep source images outside out/; `save` copies them to out/media/.

Example:

    import altair as alt, polars as pl
    from pumpup import report
    df = pl.read_csv("input/orders.csv")
    by_region = alt.Chart(df).mark_bar().encode(x="region", y="sum(amount)")
    report.save(
        "sales",
        report.metric("Revenue", "$1.2M", id="rev", change="+4%", intent="positive"),
        report.chart(by_region, id="by_region", dataset="orders", title="By region"),
        report.toggle(report.datatable(df, id="rows", dataset="orders"), id="raw", title="Orders"),
        title="Weekly sales",
        publish=True,
    )

`python -m pumpup reference` prints this guide and every function's signature; `python -m pumpup.report schema`
prints the JSON Schema.
"""

import shutil
import sys
from pathlib import Path
from typing import Any, Literal

import altair as alt
import msgspec
import polars as pl

from pumpup._rpc import client, types
from pumpup._rpc.types import AttachArea

__all__ = [
    "chart",
    "datatable",
    "group",
    "markdown",
    "media",
    "metric",
    "save",
    "select",
    "toggle",
]

OUT = Path("out")


# dict=True: a block carries its frame or media file as an attribute that is not encoded.
class Block(
    msgspec.Struct,
    tag_field="type",
    kw_only=True,
    omit_defaults=True,
    forbid_unknown_fields=True,
    dict=True,
):
    id: str
    title: str | None = None


class Markdown(Block, tag="markdown"):
    text: str


class Chart(Block, tag="chart"):
    dataset: str
    spec: dict[str, Any]


class DataTable(Block, tag="datatable"):
    dataset: str


class Metric(Block, tag="metric"):
    label: str
    value: str
    change: str | None = None
    intent: Literal["positive", "negative", "neutral"] | None = None


class Group(Block, tag="group"):
    blocks: list[AnyBlock]
    columns: int | None = None


class Toggle(Block, tag="toggle"):
    blocks: list[AnyBlock]


class Select(Block, tag="select"):
    blocks: list[AnyBlock]


class Media(Block, tag="media"):
    # a key of Report.files
    src: str
    alt: str | None = None


type AnyBlock = Markdown | Chart | DataTable | Metric | Group | Toggle | Select | Media


class Report(msgspec.Struct, kw_only=True, omit_defaults=True, forbid_unknown_fields=True):
    version: Literal[1]
    title: str | None = None
    # a dataset name or image file name to its path, relative to the report
    files: dict[str, str] = {}
    blocks: list[AnyBlock]


def markdown(text: str, *, id: str, title: str | None = None) -> Markdown:
    """A Markdown text block."""
    return Markdown(id=id, title=title, text=text)


def chart(
    chart: alt.TopLevelMixin,
    *,
    id: str,
    dataset: str | None = None,
    title: str | None = None,
) -> Chart:
    """An Altair chart whose top-level data is a polars DataFrame. The dataset name defaults to the id."""
    frame = chart.data
    name = dataset or id
    _check_dataset_name(name)
    if not isinstance(frame, pl.DataFrame):
        raise TypeError(
            f"chart {id!r}: the chart's top-level data must be a polars DataFrame, got {type(frame).__name__}"
        )
    # an empty copy: Altair infers field types from the column types alone, and does not serialise the rows
    spec = chart.properties(data=frame.head(0)).to_dict()
    # a layer or concat with its own DataFrame adds a dataset this block cannot carry
    if len(spec.get("datasets", {})) > 1:
        raise ValueError(f"chart {id!r}: use one DataFrame per chart, on the top-level chart only")
    # The rows travel as Parquet: drop Altair's inline copy and point the spec at the named dataset.
    spec.pop("datasets", None)
    spec["data"] = {"name": name}
    block = Chart(id=id, title=title, dataset=name, spec=spec)
    block.frame = frame  # ty: ignore[missing-attribute]
    return block


def datatable(df: pl.DataFrame, *, id: str, dataset: str | None = None, title: str | None = None) -> DataTable:
    """A data table over a polars DataFrame. The dataset name defaults to the id."""
    if not isinstance(df, pl.DataFrame):
        raise TypeError(
            f"datatable {id!r}: expected a polars DataFrame, got {type(df).__name__}; use pl.from_pandas(df)"
        )
    _check_dataset_name(dataset or id)
    block = DataTable(id=id, title=title, dataset=dataset or id)
    block.frame = df  # ty: ignore[missing-attribute]
    return block


def _check_dataset_name(name: str) -> None:
    if "/" in name:
        raise ValueError(f"dataset name {name!r}: no '/' allowed, it names the file out/data/<name>.parquet")


def metric(
    label: str,
    value: str,
    *,
    id: str,
    change: str | None = None,
    intent: Literal["positive", "negative", "neutral"] | None = None,
    title: str | None = None,
) -> Metric:
    """A headline number: `value` with an optional `change` (e.g. "+4%") and its `intent`."""
    return Metric(id=id, title=title, label=label, value=value, change=change, intent=intent)


def group(*blocks: AnyBlock, id: str, columns: int | None = None, title: str | None = None) -> Group:
    """Blocks laid out together, in `columns` columns if given."""
    return Group(id=id, title=title, blocks=list(blocks), columns=columns)


def toggle(*blocks: AnyBlock, id: str, title: str) -> Toggle:
    """Blocks folded under `title`, closed by default."""
    return Toggle(id=id, title=title, blocks=list(blocks))


def select(*blocks: AnyBlock, id: str, title: str | None = None) -> Select:
    """Tabs: each child's title is its tab label."""
    untitled = [b.id for b in blocks if b.title is None]
    if untitled:
        raise ValueError(f"select {id!r}: every tab needs a title, missing on {untitled}")
    return Select(id=id, title=title, blocks=list(blocks))


def media(path: str | Path, *, id: str, alt: str | None = None, title: str | None = None) -> Media:
    """An image file; `save` copies it to out/media/."""
    source = Path(path)
    if source.resolve().is_relative_to(OUT.resolve()):
        raise ValueError(f"media {id!r}: keep source images outside out/; save copies them to out/media/")
    block = Media(id=id, title=title, src=source.name, alt=alt)
    block.file = source  # ty: ignore[missing-attribute]
    return block


def save(
    name: str,
    *blocks: AnyBlock,
    title: str | None = None,
    area: AttachArea = "OUTPUT",
    replace: bool = False,
    publish: bool = False,
) -> list[str]:
    """Write the report's files and store them on the run, in `area`; `replace` replaces files of the same
    names. Returns the paths of the report and its files on the run."""
    path = _write(name, *blocks, title=title)
    # the full path: the workspace is mounted at the same path in the sandbox, whatever the script's directory
    req = types.SaveReportReq(path=str(path.resolve()), area=area, replace=replace, publish=publish)
    return client().reports.save(req).paths


def _write(name: str, *blocks: AnyBlock, title: str | None = None) -> Path:
    """Write out/reports/<name>.json with its datasets and media. Returns the report path."""
    all_blocks = list(_walk_blocks(blocks))
    _check_unique_ids(all_blocks)
    frames = _collect_frames(all_blocks)
    files = _collect_media(all_blocks)
    # each file becomes a run file named by its file name
    clashes = sorted({f"{dataset}.parquet" for dataset in frames} & files.keys())
    if clashes:
        raise ValueError(f"file names used by both a dataset and a media file: {clashes}; rename one")

    for dataset, frame in frames.items():
        (OUT / "data").mkdir(parents=True, exist_ok=True)
        frame.write_parquet(OUT / "data" / f"{dataset}.parquet", compression="zstd")
    for file_name, source in files.items():
        (OUT / "media").mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, OUT / "media" / file_name)

    report = Report(
        version=1,
        title=title,
        files={dataset: f"../data/{dataset}.parquet" for dataset in frames}
        | {file_name: f"../media/{file_name}" for file_name in files},
        blocks=list(blocks),
    )
    path = OUT / "reports" / f"{name}.json"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(msgspec.json.format(msgspec.json.encode(report), indent=2))
    return path


def _walk_blocks(blocks):
    for b in blocks:
        yield b
        if isinstance(b, (Group, Toggle, Select)):
            yield from _walk_blocks(b.blocks)


def _check_unique_ids(blocks: list[AnyBlock]) -> None:
    seen = set()
    duplicates = {b.id for b in blocks if b.id in seen or seen.add(b.id)}  # ty: ignore[redundant-condition]
    if duplicates:
        raise ValueError(f"duplicate block ids: {sorted(duplicates)}")


def _collect_frames(blocks: list[AnyBlock]) -> dict[str, pl.DataFrame]:
    """One frame per dataset name; the same name on two different frames is an error."""
    frames: dict[str, pl.DataFrame] = {}
    for b in blocks:
        if isinstance(b, (Chart, DataTable)) and frames.setdefault(b.dataset, b.frame) is not b.frame:  # ty: ignore[missing-attribute]
            raise ValueError(
                f"dataset {b.dataset!r} is used with two different DataFrames; give one a new dataset name"
            )
    return frames


def _collect_media(blocks: list[AnyBlock]) -> dict[str, Path]:
    files: dict[str, Path] = {}
    for b in blocks:
        if isinstance(b, Media) and files.setdefault(b.file.name, b.file).resolve() != b.file.resolve():  # ty: ignore[missing-attribute]
            raise ValueError(f"two media files are named {b.file.name!r}; rename one")  # ty: ignore[missing-attribute]
    return files


if __name__ == "__main__":
    if sys.argv[1:] != ["schema"]:
        sys.exit("usage: python -m pumpup.report schema")
    sys.stdout.buffer.write(msgspec.json.format(msgspec.json.encode(msgspec.json.schema(Report)), indent=2) + b"\n")
