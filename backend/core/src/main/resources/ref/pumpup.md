Python Library Documentation: module pumpup.report in pumpup

NAME
    pumpup.report - Build a Pump Up report: a JSON block tree plus its files (one Parquet file per dataset, and images). Datapane-inspired.

DESCRIPTION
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

FUNCTIONS
    chart(
        chart: alt.TopLevelMixin,
        *,
        id: str,
        dataset: str | None = None,
        title: str | None = None
    ) -> Chart
        An Altair chart whose top-level data is a polars DataFrame. The dataset name defaults to the id.

    datatable(
        df: pl.DataFrame,
        *,
        id: str,
        dataset: str | None = None,
        title: str | None = None
    ) -> DataTable
        A data table over a polars DataFrame. The dataset name defaults to the id.

    group(
        *blocks: AnyBlock,
        id: str,
        columns: int | None = None,
        title: str | None = None
    ) -> Group
        Blocks laid out together, in `columns` columns if given.

    markdown(text: str, *, id: str, title: str | None = None) -> Markdown
        A Markdown text block.

    media(
        path: str | Path,
        *,
        id: str,
        alt: str | None = None,
        title: str | None = None
    ) -> Media
        An image file; `save` copies it to out/media/.

    metric(
        label: str,
        value: str,
        *,
        id: str,
        change: str | None = None,
        intent: Literal['positive', 'negative', 'neutral'] | None = None,
        title: str | None = None
    ) -> Metric
        A headline number: `value` with an optional `change` (e.g. "+4%") and its `intent`.

    save(
        name: str,
        *blocks: AnyBlock,
        title: str | None = None,
        area: AttachArea = 'OUTPUT',
        replace: bool = False,
        publish: bool = False
    ) -> list[str]
        Write the report's files and store them on the run, in `area`; `replace` replaces files of the same
        names. Returns the paths of the report and its files on the run.

    select(*blocks: AnyBlock, id: str, title: str | None = None) -> Select
        Tabs: each child's title is its tab label.

    toggle(*blocks: AnyBlock, id: str, title: str) -> Toggle
        Blocks folded under `title`, closed by default.

Python Library Documentation: module pumpup.tables in pumpup

NAME
    pumpup.tables - Read and write the project's tables from Python, through the Pump Up app.

DESCRIPTION
    - `find` and `aggregate` return a polars DataFrame of at most 10,000 rows. A field that some rows lack is null there.
    - `insert` and `upsert` take at most 1,000 rows, as a DataFrame or a list of dicts, and write all of them or none.
      Every row holds the table's key field as text. `insert` refuses a key the table already has; `upsert` replaces it.
    - `update` applies one AtomicPatch per row key, all in one write; `delete` removes one row.
    - Writes are refused while the run waits for a person or for other runs.

    Example:

        from pumpup import tables
        seen = tables.find("listings", {"status": "open"}, sort={"price": 1}, fields=["listing_id", "price"])
        tables.upsert("listings", [{"listing_id": "123", "status": "seen", "price": 410}])
        tables.update("listings", {"123": tables.AtomicPatch(inc={"views": 1})})

FUNCTIONS
    aggregate(table: str, pipeline: list[dict[str, Any]]) -> pl.DataFrame
        The result of a Mongo aggregation `pipeline` over the table's rows (counts, totals, group-bys).

    delete(table: str, key: str) -> None
        Remove the row with this key.

    find(
        table: str,
        filter: dict[str, Any] | None = None,
        *,
        sort: dict[str, Any] | None = None,
        fields: list[str] | None = None,
        limit: int | None = None
    ) -> pl.DataFrame
        The rows matching a Mongo `filter`, in `sort` order (1 up, -1 down), with only `fields` when given.

    insert(table: str, rows: Rows) -> int
        Add new rows; returns how many were written.

    update(table: str, patches: dict[str, AtomicPatch]) -> list[RowResult]
        Change fields of the rows with these keys; a row missing from the table refuses the whole update.

    upsert(table: str, rows: Rows) -> int
        Write whole rows, replacing a row with the same key; returns how many were written.

Python Library Documentation: module pumpup.scratchpad in pumpup

NAME
    pumpup.scratchpad - Read and change the project's scratch pad from Python, through the Pump Up app.

DESCRIPTION
    The scratch pad holds project-wide counters, locks and flags as top-level keys. A change is one AtomicPatch, applied
    in one atomic write; it is refused while the run waits for a person or for other runs.

    Example:

        from pumpup import scratchpad
        pad = scratchpad.get()
        scratchpad.update(scratchpad.AtomicPatch(inc={"runs": 1}, set={"last_region": "east"}))

FUNCTIONS
    get() -> dict[str, Any]
        The scratch pad's keys and values.

    update(patch: AtomicPatch) -> ScratchPadResult
        Apply `patch`; `applied` is false when a setOnce key was already set, and nothing changed.
