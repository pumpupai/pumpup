from types import SimpleNamespace

import polars as pl
import pytest

from pumpup import report, scratchpad, tables
from pumpup._rpc import types


class FakeProcedures:
    """Records each request and answers with the response its procedure was given."""

    def __init__(self, **responses):
        self.requests = []
        self._responses = responses

    def __getattr__(self, name):
        def call(req):
            self.requests.append(req)
            return self._responses[name]

        return call


@pytest.fixture
def fake(monkeypatch):
    procs = SimpleNamespace(tables=None, scratchPad=None, reports=None)
    for module in (tables, scratchpad, report):
        monkeypatch.setattr(module, "client", lambda: procs)
    return procs


def test_find_fills_a_field_some_rows_lack_with_null(fake):
    rows = [{"id": "1", "price": 10}] * 150 + [{"id": "2", "price": 20, "status": "open"}]
    fake.tables = FakeProcedures(find=types.RowsResp(rows=rows))

    df = tables.find("listings", {"price": {"$gt": 5}}, sort={"price": 1})

    assert df.columns == ["id", "price", "status"]
    assert df["status"].null_count() == 150
    assert fake.tables.requests == [
        types.FindReq(table="listings", filter={"price": {"$gt": 5}}, sort={"price": 1}, fields=[], limit=None)
    ]


def test_find_with_no_rows_is_an_empty_frame(fake):
    fake.tables = FakeProcedures(find=types.RowsResp(rows=[]))

    assert tables.find("listings").is_empty()


def test_find_reads_a_field_of_mixed_types_as_text(fake):
    fake.tables = FakeProcedures(find=types.RowsResp(rows=[{"id": "1", "price": 410}, {"id": "2", "price": "410"}]))

    df = tables.find("listings")

    assert df["price"].to_list() == ["410", "410"]


def test_upsert_sends_a_frame_as_rows(fake):
    fake.tables = FakeProcedures(upsertRows=types.CountResp(count=2))

    count = tables.upsert("listings", pl.DataFrame({"id": ["1", "2"], "price": [10, 20]}))

    assert count == 2
    assert fake.tables.requests[0].rows == [{"id": "1", "price": 10}, {"id": "2", "price": 20}]


def test_update_sends_a_patch_with_only_the_operations_given(fake):
    fake.tables = FakeProcedures(updateRows=types.RowResultsResp(results=[]))

    tables.update("listings", {"1": tables.AtomicPatch(inc={"views": 1})})

    patch = fake.tables.requests[0].patches["1"]
    assert patch == types.AtomicPatch(inc={"views": 1}, set={}, setOnce={}, unset=[], append={}, addToSet={})


def test_scratchpad_update_returns_the_result(fake):
    result = types.ScratchPadResult(applied=False, scratchPad={"lock": "run-1"})
    fake.scratchPad = FakeProcedures(patch=result)

    assert scratchpad.update(scratchpad.AtomicPatch(setOnce={"lock": "run-2"})) is result


def test_save_stores_the_written_report_by_its_full_path(fake, tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    fake.reports = FakeProcedures(save=types.PathsResp(paths=["output/sales.json"]))

    paths = report.save("sales", report.markdown("hi", id="m"), publish=True)

    assert paths == ["output/sales.json"]
    assert fake.reports.requests == [
        types.SaveReportReq(
            path=str(tmp_path / "out" / "reports" / "sales.json"), area="OUTPUT", replace=False, publish=True
        )
    ]


def test_write_needs_no_app(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    monkeypatch.delenv("JRPC_URL", raising=False)

    assert report._write("sales", report.markdown("hi", id="m")).exists()
