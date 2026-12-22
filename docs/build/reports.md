---
title: "Reports"
description: "Publish charts, tables, and summaries to Results so your team can review them after each run."
---

A report can show how many customers finished setup this week and list the accounts that need help. Agents can include charts, sortable tables, figures, images, and written summaries.

## Add a report to a workflow

Only project owners can change what a workflow publishes. Tell **Assistant** what to include, when to create the report, and where to publish it.

```text
At the end of each daily run, count the accounts that started, finished, or stopped during setup.
Show a bar chart by signup date and a table of accounts that need help.
Publish the report to Results.
```

## View reports and Markdown files

Select a **Report** card to open the report. Markdown (`.md`) files open in the same viewer.

| Where to look | What you'll find |
| --- | --- |
| **Results** | Reports and files published for the project |
| **Output** on a run page | Files and reports from that run |
| An **Inbox** request | A report the agent attached for review |

## Browse Results

1. Open **Results** in the sidebar. The newest items appear first.
2. Filter by agent or date range.
3. Select the run link on a card to see how the agent produced the report.

Only top-level runs publish to **Results**. With [parallel runs](../runs/parallel-runs.md), the parent run can combine the child runs' findings and publish one report.

Deleting a run removes the results it published.

See the [technical reference](../reference/architecture.md#reports) for chart formats and dataset limits.

## See also

- [Tables](./tables.md)
- [Track progress and results](../runs/track.md)
- [Technical reference](../reference/architecture.md)
