---
title: "Features"
description: "Choose how agents do the work, which tools they use, and how you and your team interact with them."
---

## Agent harness

Pump Up runs your agents, saves their progress, and resumes work after a pause. In [Assistant](../build/projects.md), describe a job or choose a [skill](../examples/skills.md) under **Start from a skill**.

| To do this | Use |
| --- | --- |
| Set goals, rules, and approval requirements | [Agent instructions](../build/instructions.md) |
| Define the steps an agent can take and which steps can follow | [Agent workflows](../build/workflows.md) |
| Test one case or run a job on demand | [Manual runs](../runs/start.md#start-a-run-manually) |
| Start work at a set time, on a form submission, or when another service sends an event | [Schedules](../runs/schedules.md), [forms](../runs/forms.md), or [webhooks](../connections/webhooks.md) |
| Keep each case's conversation and files separate | [One context per run](../reference/architecture.md#one-context-per-run) |
| Divide a batch among agents and combine the results | [Parallel runs](../runs/parallel-runs.md) |
| Pause for a decision, recover after a restart, or retry a temporary failure | [Durable execution](../reference/architecture.md#durable-execution) |
| Change how an agent handles the next case | [Review a run with Assistant](../build/projects.md#improve-and-change-a-workflow) |

## Tools and data

### Built-in connections

[Connect a service](../connections/services.md) from the directory. Agents use the permissions of the connected account.

| Category | Services |
| --- | --- |
| Google Workspace | Gmail, Drive, Docs, Sheets, Slides, Calendar, Contacts |
| Sales | Attio, HubSpot, Apollo, Close |
| Product and development | Linear, GitHub, PostHog, Sentry, Vercel, Supabase |
| Documents, tasks, and meetings | Notion, Airtable, Asana, Atlassian, ClickUp, Granola, Fireflies |
| Finance | Stripe, Mercury, Ramp |
| Communication | Slack, Resend |

### Custom MCP servers

An organization admin can [connect a custom MCP server](../connections/mcp.md) at a public HTTPS address. A project owner can then give agents in that project access to its tools.

### Files, data, and code

- Give agents [reference files](../build/context.md) or ask them to search the web and read URLs.
- Store records in [shared tables](../build/tables.md) and small values in the [scratch pad](../build/context.md#metadata-and-scratch-pad).
- Query data in memory with [DuckDB SQL](../reference/architecture.md#python-sandbox).
- Run [Python scripts in a sandbox](../build/python-sandbox.md) to process files, apply formulas, or call APIs.
- Store API keys in [Secrets](../connections/secrets.md). Pump Up removes secret values from command output.

## User interfaces

| When you need to | Open |
| --- | --- |
| Collect input from your team or embed a form on your website | [Forms](../runs/forms.md) |
| See which cases are at each step | [Progress](../runs/track.md) in board or list view |
| Review a proposed action or provide missing information | [Inbox](../runs/inbox.md) |
| Look up records that agents saved across runs | [Tables](../build/tables.md#view-tables) |
| Explore interactive reports, charts, and files | [Results](../runs/results.md) |

## Collaboration

- [Add project members](../workspace/team.md) to run agents and review their work. Give owner access to people who need to change the app.
- [Approve or edit a draft](../runs/inbox.md#handle-an-approval-checkpoint) or [answer a question](../runs/inbox.md#answer-an-information-request) in the shared Inbox.
- [Connect Slack for agents](../connections/services.md#connect-slack-for-agents) to let them search messages and post updates.
- On Pump Up Cloud, [send requests and agent notes to Slack](../workspace/notifications.md#send-checkpoints-and-notes-to-slack) or receive them by email or web push.

## Observability

- [Inspect a run](../runs/track.md#inspect-a-run) to trace its inputs, tool calls, approvals, and output.
- [Open workspace logs](../runs/track.md#where-to-monitor-workflows) to find events across projects by agent, run, or date.
- On Pump Up Cloud, [get error alerts](../workspace/notifications.md#what-triggers-notifications) by email or web push.
- [Check a failed run](../runs/track.md#run-statuses) and [resume it](../runs/stop-resume.md#resume-a-run) after you fix the problem. Runs stopped by an expired connection can [resume automatically](../connections/services.md#reconnect-a-service).

## See also

- [How Pump Up works](./how-it-works.md)
- [Agent harness](../reference/architecture.md) and [platform limits](../reference/limits.md)
