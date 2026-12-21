import json

import altair as alt
import polars as pl
import pytest

from pumpup import report

ORDERS = pl.DataFrame({"region": ["east", "west"], "revenue": [10.0, 20.0]})


@pytest.fixture(autouse=True)
def in_tmp(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)


def bar(df):
    return alt.Chart(df).mark_bar().encode(x="region", y="sum(revenue)")  # ty: ignore[missing-attribute]


def test_chart_points_spec_at_named_dataset_with_inferred_types():
    block = report.chart(bar(ORDERS), id="by_region")

    assert block.dataset == "by_region"
    assert block.spec["data"] == {"name": "by_region"}
    assert "datasets" not in block.spec
    assert block.spec["encoding"]["x"] == {"field": "region", "type": "nominal"}


def test_chart_over_more_rows_than_altairs_limit():
    big = pl.DataFrame({"region": ["east"] * 6000, "revenue": [1.0] * 6000})

    block = report.chart(bar(big), id="big")

    assert block.frame is big  # ty: ignore[missing-attribute]


def test_one_chart_is_a_report():
    path = report._write("sales", report.chart(bar(ORDERS), id="by_region"), title="Sales")

    saved = json.loads(path.read_text())
    assert saved["version"] == 1
    assert saved["title"] == "Sales"
    assert saved["files"] == {"by_region": "../data/by_region.parquet"}
    assert [b["type"] for b in saved["blocks"]] == ["chart"]
    assert pl.read_parquet("out/data/by_region.parquet").equals(ORDERS)


def test_dataset_shared_by_chart_and_table_is_written_once():
    path = report._write(
        "sales",
        report.chart(bar(ORDERS), id="by_region", dataset="orders"),
        report.group(report.datatable(ORDERS, id="rows", dataset="orders"), id="g"),
    )

    assert json.loads(path.read_text())["files"] == {"orders": "../data/orders.parquet"}


def test_dataset_name_on_two_frames_is_refused():
    other = ORDERS.head(1)
    with pytest.raises(ValueError, match="'orders' is used with two different DataFrames"):
        report._write(
            "sales",
            report.chart(bar(ORDERS), id="a", dataset="orders"),
            report.datatable(other, id="b", dataset="orders"),
        )


def test_media_is_copied_and_named_in_files(tmp_path):
    photo = tmp_path / "photo.png"
    photo.write_bytes(b"png")

    path = report._write("r", report.media(photo, id="p", alt="A photo"))

    saved = json.loads(path.read_text())
    assert saved["files"] == {"photo.png": "../media/photo.png"}
    assert saved["blocks"][0]["src"] == "photo.png"
    assert (path.parent / "../media/photo.png").read_bytes() == b"png"


def test_dataset_and_media_with_one_file_name_are_refused(tmp_path):
    photo = tmp_path / "orders.parquet"
    photo.write_bytes(b"png")
    with pytest.raises(ValueError, match=r"both a dataset and a media file: \['orders.parquet'\]"):
        report._write("r", report.datatable(ORDERS, id="orders"), report.media(photo, id="p"))


def test_duplicate_ids_are_refused():
    with pytest.raises(ValueError, match=r"duplicate block ids: \['x'\]"):
        report._write(
            "r",
            report.markdown("a", id="x"),
            report.toggle(report.markdown("b", id="x"), id="t", title="T"),
        )


def test_select_tabs_need_titles():
    with pytest.raises(ValueError, match="every tab needs a title"):
        report.select(report.markdown("a", id="a"), id="tabs")


def test_chart_without_polars_data_is_refused():
    with pytest.raises(TypeError, match="must be a polars DataFrame"):
        report.chart(bar(ORDERS.to_pandas()), id="c")


def test_dataset_name_with_a_slash_is_refused():
    with pytest.raises(ValueError, match="no '/' allowed"):
        report.datatable(ORDERS, id="t", dataset="sales/q1")


def test_media_already_under_out_is_refused():
    photo = report.OUT / "media" / "photo.png"
    photo.parent.mkdir(parents=True)
    photo.write_bytes(b"png")
    with pytest.raises(ValueError, match="keep source images outside out/"):
        report.media(photo, id="p")


def test_chart_with_a_second_dataframe_is_refused():
    layered = alt.layer(
        alt.Chart().mark_bar().encode(x="region", y="revenue"),  # ty: ignore[missing-attribute]
        alt.Chart(ORDERS.head(1)).mark_point().encode(x="region", y="revenue"),  # ty: ignore[missing-attribute]
        data=ORDERS,
    )
    with pytest.raises(ValueError, match="one DataFrame per chart"):
        report.chart(layered, id="c")


def test_layers_sharing_the_top_level_dataframe_are_kept():
    layered = alt.layer(
        alt.Chart().mark_bar().encode(x="region", y="revenue"),  # ty: ignore[missing-attribute]
        alt.Chart().mark_point().encode(x="region", y="revenue"),  # ty: ignore[missing-attribute]
        data=ORDERS,
    )

    block = report.chart(layered, id="c")

    assert block.spec["data"] == {"name": "c"}
