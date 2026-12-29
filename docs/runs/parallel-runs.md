---
title: "Parallel runs"
description: "Process several items at once, track each run, and combine the results."
---

An agent can start a separate run for each item in a list. For example, one agent can find the accounts that stopped during setup. A second agent can investigate each account in parallel.

The run that starts the work is the **parent run**. Each investigation is a **child run** with its own input, history, and output.

## Ask Assistant for parallel work

Tell **Assistant** how to split the work and what the parent should do with the results.

```text
Find the accounts that stopped during setup this week.
Investigate each account in a separate run.
Wait for all the investigations, then summarize the findings in one report.
```

The parent can also continue without waiting if it does not need the results.

## Track parallel runs

1. Open the parent run. **Started runs** shows how many child runs have finished. Runs that need attention appear first.
2. Select a child run to check its progress and output. If it needs a decision, [answer the request in the Inbox](./inbox.md).
3. Use the **Started by** link to return to the parent.

A parent that is waiting for child runs still shows **Running**. You can also find each child run on its agent's **Progress** board.

## Stop or delete a parent run

If you stop or delete a parent while it waits, Pump Up stops the active child runs it is waiting for. Child runs that the parent started without waiting continue independently.

See [Structured concurrency](../reference/architecture.md#structured-concurrency) for wait options, nesting limits, and file handling.

## See also

- [Start a run](./start.md)
- [Track progress and results](./track.md)
- [Stop or resume a run](./stop-resume.md)
- [Technical reference](../reference/architecture.md)
