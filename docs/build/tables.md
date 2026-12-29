---
title: "Tables"
description: "Keep a record of what agents have checked and what they found."
---

All agents in a project can read and update the same tables. For example, an agent can look up an account before it sends a reminder. If the table shows that another agent sent one today, the agent can skip that account.

## Create a table

Only project owners can create or change tables. In **Assistant**, describe the records you need and the value that identifies each row.

```text
Create a table of customer accounts. Use the account ID as the unique key.
Include the company name, stage, owner, and date of the last check.
Have the agent look up each account before it starts and update the row when it finishes.
```

Assistant sets up the table and adds the rules for reading and updating it to the agent's instructions.

## View tables

1. Open **Tables** in the sidebar.
2. Select a table at the top of the page.

The newest rows appear first. The key column stays on the left as you scroll. The page is read-only. A project owner can ask Assistant to change or remove rows, clear a table, or delete it.

## Ask questions about your data

Any project member can ask Assistant for counts, totals, or summaries.

```text
How many accounts are in the For review stage? Show the count for each owner.
```

Agents can also use table data in [reports](./reports.md).

## Tables vs. scratch pad

Use a table when each item needs its own row, such as a list of orders. Use the [scratch pad](./context.md#metadata-and-scratch-pad) for a few shared values, such as the time of the last check.

See [Tables and shared state](../reference/architecture.md#tables-and-shared-state) for row sizes, query limits, and Python access.

## See also

- [Reports](./reports.md)
- [Python scripts and sandbox](./python-sandbox.md)
- [Add files and context](./context.md)
- [Technical reference](../reference/architecture.md)
