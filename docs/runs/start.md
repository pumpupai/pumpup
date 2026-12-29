---
title: "Start a run"
description: "Choose what starts a run or start one yourself with a message, data, or files."
---

Use a manual run to test an agent or check one case. For recurring work, choose what should start each run.

| Start a run | Example |
| --- | --- |
| [On a schedule](./schedules.md) | Check product usage every 6 hours |
| [From a webhook](../connections/webhooks.md) | Review a ticket when a customer opens it |
| [From a form](./forms.md) | Route a demo request to the right person |
| [From another agent](./parallel-runs.md) | Review each account in a list separately |
| [Manually](#start-a-run-manually) | Check one account after you change a rule |

## Start a run manually

Project members and owners can start runs. A manual run uses the same connections as a scheduled run. It can change records or send messages.

1. Open **Agents** in the sidebar.
2. On the agent's card, select **Full instructions and runs**.
3. Select **Create manual run**.
4. Fill in any of the optional fields below.
5. Select **Create run**. Pump Up opens the run page.

![HackerNews Scout overview with Create manual run above the list of recent runs](../images/run-overview.jpg)

| Field | What to enter |
| --- | --- |
| **Run name** | A label such as `Check account 4821` |
| **Input text** | Instructions for this run only |
| **Input data** | A JSON object with details about the case |
| **Input files** | [Supported files](../build/context.md#supported-file-types) up to 50 MB each |

You can also ask **Assistant** to start a run.

## Start on a schedule

A project owner can open **Triggers** > **Schedules** and select **Edit with Assistant**. Give the time, time zone, and how often to run the agent.

```text
Check PostHog for accounts that stopped during setup every six hours, starting at 8 AM Pacific time.
```

## Start from a webhook

A project owner can [connect a webhook](../connections/webhooks.md). Each event starts a run with the JSON data the service sends.

## Start from a form

Each submission starts a run with the answers and any uploaded files. Use a [form](./forms.md) inside Pump Up, share a public link, or embed the form on your site.

## Start from another agent

An agent can start runs of another agent in the same project. It can wait for the results or continue its own work. See [Parallel runs](./parallel-runs.md).

## See also

- [Schedule runs](./schedules.md)
- [Forms](./forms.md)
- [Parallel runs](./parallel-runs.md)
- [Start runs from a webhook](../connections/webhooks.md)
