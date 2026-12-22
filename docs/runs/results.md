---
title: "Find results"
description: "Find a report, trace it to the run that produced it, or look up a record an agent saved."
---

Open the project that ran the job. If you can't see it, [ask a project owner for access](../help/troubleshooting.md#i-cannot-see-a-project).

| What you're looking for | Where to look |
| --- | --- |
| A report or file published for the project | **Results** |
| One record, such as an approved agenda | [Tables](../build/tables.md#view-tables) |
| A draft waiting for your approval | [Inbox](./inbox.md) > **Requests** |
| A file or value produced by one run | **Output** on the [run page](./track.md#inspect-a-run) |

## Trace a report to its source

1. Open **Results**. The newest items appear first. Filter by agent or date range.
2. Select the **Report** card to see the charts and tables. Markdown files open in the same viewer.
3. Select the run link on the card. Compare **Input** with **Output** and expand a step under **Progress** to check the agent's work.

In this run, HackerNews Scout scanned 29 items. Open the report in **Output** to read the summary, or download the Parquet files to inspect individual items.

![HackerNews Scout run with a report and two Parquet files in Output](../images/run-output.jpg)

## Find a missing result

A run can produce a file without publishing it to **Results**. Check **Output** on the run. If a download link has expired, reload the page to get a new link.

For [parallel runs](./parallel-runs.md), open **Started runs** on the parent to see each child's output. Only top-level runs publish to **Results**. A project owner can [ask Assistant to publish a combined report](../build/reports.md#add-a-report-to-a-workflow).

Deleting a run removes the results it published.
