# Reports

An agent's structured result: a JSON block tree plus its data files, built in the sandbox and saved as run files. Datapane-inspired. Epic #220; the SPA renderer is #294.

## Format (v1)

`out/reports/<name>.json` — `{version, title, files, blocks}`.

- **Blocks:** `markdown`, `chart`, `datatable`, `metric`, `group`, `toggle`, `select` (tabs), `media` (an image). Each has an `id` unique in the report and an optional `title`.
- **Charts are Vega-Lite** with a named data source (`data: {name}`); the renderer injects the rows. Data never sits in the report.
- **`files`** maps a name to a path relative to the report: a dataset to `../data/<dataset>.parquet`, an image to `../media/<file>`. A chart or datatable's `dataset` and a media block's `src` are keys of it. Once saved, each value is the file's upload id.

## Authoring

`pylib/pumpup/report.py`, installed in the sandbox image. Blocks are msgspec structs. `mise run //pylib:report-resources` exports the JSON Schema to `backend/src/main/resources/report/report.schema.json` and `python -m pumpup reference` (the guides and signatures of `report`, `tables` and `scratchpad`) to `resources/ref/pumpup.md`, so the Python is the single source. A chart is an Altair chart on a polars DataFrame; the library keeps Altair's spec with the rows stripped and writes the rows as zstd Parquet.

- **Run agent:** `agent/system.jte` has a short guide and one example; the full reference is `python -m pumpup reference` in the sandbox.
- **Assistant:** writes a report a run makes every time as a script, up front (`chat/plan.jte`). It has no sandbox, so it reads the same reference with `readText` on `ref/pumpup.md`. The script saves its own report (area OUTPUT), so the step only runs it.

## Save

`report.save` writes the files, then calls `reports.save` over the sandbox RPC (`hosted-agent.md`), which calls `ReportService.save` with the call's run and agent and, with `publish`, publishes the report. `report._write` writes the files only, for tests. It checks the report against the schema, resolves every file in the workspace and checks names (refused unless `replace`), all before the first upload. It then uploads the files and the rewritten report (`application/vnd.pumpup.report+json`), and adds them all to the area in one AGENT `action` event, the report first.

## Render

`frontend/src/ui/common/components/report/`: `ReportView` takes an upload id. A report file shows as a "Report" card (`Attachments`, on the run page, requests and the Results page) or a link row (any area), and both open it in a modal. A Markdown file (`text/markdown`) opens in the same modal: `loadReport` wraps it as a one-block report. The renderer code (Vega, hyparquet) is a lazy chunk loaded on first open. The report's datasets and images still show as their own files.

- **Data:** `hooks/reports.ts` fetches the report JSON and Parquet by signed URL, so the files bucket has a GET CORS rule (`origin *`; the signed URL is the credential). hyparquet decodes in the browser: INT64 to number, dates and naive timestamps kept at their written wall clock. A dataset over 50,000 rows shows a "too large" note on its block.
- **Charts:** vega-embed (SVG renderer) with a loader that refuses every URL and the expression interpreter (no `eval`). Styled via `vega-themes`' `vox` preset layered with our Oatmeal Mantine light/dark overlay (`reportChartTheme.ts`) and scheme-matched Vega tooltips. The rows go in the spec's `datasets`, not the view API: Vega sizes the chart on the first render only. The row cap is the only limit on expression work.
- **Types:** `reportTypes.ts` is generated from the schema by `//pylib:report-resources`.
- A bad spec, unknown file or oversized dataset fails its own block, not the report.

## Decisions

- **The renderer is the safety boundary.** The save checks only the shape. It does not check specs against the Vega-Lite schema, check columns, or apply a disallow-list. Any user can also upload a file of the report type, since `+json` counts as text in the allowlist.
- **No outline and no Report entity.** Every reader loads the whole report JSON, which stays small because the data is in Parquet.
- **The narrative is frozen:** the report's text is written once, by the run that did the work.

Known gaps: `known-issues.md`.
