"""Read and write the project's tables from Python, through the Pump Up app.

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
"""

from typing import Any

import polars as pl

from pumpup._rpc import client, types
from pumpup._rpc.types import AtomicPatch, RowResult

# AtomicPatch and RowResult are importable from here, but left out of the reference, which would list every Struct method
__all__ = ["aggregate", "delete", "find", "insert", "update", "upsert"]

type Rows = pl.DataFrame | list[dict[str, Any]]


def find(
    table: str,
    filter: dict[str, Any] | None = None,
    *,
    sort: dict[str, Any] | None = None,
    fields: list[str] | None = None,
    limit: int | None = None,
) -> pl.DataFrame:
    """The rows matching a Mongo `filter`, in `sort` order (1 up, -1 down), with only `fields` when given."""
    req = types.FindReq(table=table, filter=filter or {}, sort=sort or {}, fields=fields or [], limit=limit)
    return _mk_frame(client().tables.find(req).rows)


def aggregate(table: str, pipeline: list[dict[str, Any]]) -> pl.DataFrame:
    """The result of a Mongo aggregation `pipeline` over the table's rows (counts, totals, group-bys)."""
    req = types.AggregateReq(table=table, pipeline=pipeline)
    return _mk_frame(client().tables.aggregate(req).rows)


def _mk_frame(rows: list[dict[str, Any]]) -> pl.DataFrame:
    # every row decides the columns, not only the first 100; a field of mixed types becomes text
    return pl.DataFrame(rows, infer_schema_length=None, strict=False)


def insert(table: str, rows: Rows) -> int:
    """Add new rows; returns how many were written."""
    req = types.BulkRowsReq(table=table, rows=_mk_dicts(rows))
    return client().tables.insertRows(req).count


def upsert(table: str, rows: Rows) -> int:
    """Write whole rows, replacing a row with the same key; returns how many were written."""
    req = types.BulkRowsReq(table=table, rows=_mk_dicts(rows))
    return client().tables.upsertRows(req).count


def _mk_dicts(rows: Rows) -> list[dict[str, Any]]:
    return rows.to_dicts() if isinstance(rows, pl.DataFrame) else rows


def update(table: str, patches: dict[str, AtomicPatch]) -> list[RowResult]:
    """Change fields of the rows with these keys; a row missing from the table refuses the whole update."""
    req = types.BulkUpdateReq(table=table, patches=patches)
    return client().tables.updateRows(req).results


def delete(table: str, key: str) -> None:
    """Remove the row with this key."""
    client().tables.deleteRow(types.DeleteRowReq(table=table, key=key))
