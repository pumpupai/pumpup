---
title: "How Pump Up works"
description: "See how agents follow your rules, handle several cases at once, and pause for decisions."
---

A **project** holds the agents, tools, and data for one job. You build and change the app in **Assistant**. Once you approve the plan, the agents can work in the background even when you close Pump Up.

## Decide what the agent can do

Each agent has [instructions](../build/instructions.md), a set of tools, and a [workflow](../build/workflows.md). The instructions tell the agent what to accomplish. The workflow defines which steps it can take and when it can move between them. Within each step, the agent decides how to get the work done.

For example, a sales agent can choose which features to show in a demo based on what a prospect asks for. You can require it to get your approval before saving the agenda. If you always need the same calculation, such as a price based on seat count, give the agent a [Python script](../build/python-sandbox.md) for that step.

## Start a run for each case

A **run** is one agent working on one case. If ten people submit a [demo request form](../runs/forms.md), Pump Up starts ten runs. Each has its own input, history, and output. One run can wait for your answer while the others continue.

You can also [start a run manually](../runs/start.md#start-a-run-manually), set a [schedule](../runs/schedules.md), or send a [webhook](../connections/webhooks.md). An agent that finds a list of items can start [parallel runs](../runs/parallel-runs.md) of another agent and combine the findings in a report.

## Follow the work

Open **Agents** and select **Full instructions and runs** > **Progress**. Each column on the board is a workflow step. A run's status tells you what is happening at that step.

For example, two requests can reach the approval step together. When you approve one agenda, its card moves on. The other stays at that step with the status **Waiting for input**. [Check the run status](../runs/track.md#run-statuses) if a card stops moving.

## Review a decision

When the agenda is ready, the agent sends an approval request to the project's [Inbox](../runs/inbox.md). Any project member can review it. Select **Open run** to see the original form submission and the steps the agent took.

If you select **More** > **Edit & approve**, you can change the agenda for this demo. The run resumes with your changes. Its history records who answered and what the agent did next.

Agents can also request missing information or a file. A note under **Notifications** needs no reply.

## Decide what to keep between runs

Each run starts with its own conversation. You decide which information agents share across runs.

- Use a [table](../build/tables.md) for records such as approved agendas. An agent can look up previous demos for the same company.
- Use the [scratch pad](../build/context.md#metadata-and-scratch-pad) for a small value such as the time of the last CRM sync.
- Use a [context file](../build/context.md) for reference material such as your product guide.

To see patterns across requests, ask Assistant to publish a weekly [report](../build/reports.md) in **Results** showing the features prospects ask about most.

## Change the rules for future demos

A project owner can open a run and select **Discuss with Assistant**. For example, if a prospect asked about migrating data and the agenda missed it, ask Assistant to check for migration questions in every request.

[Changes to instructions](../build/projects.md#improve-and-change-a-workflow) apply to future runs. Active runs pick them up on the agent's next turn.

## See also

- [Build and change an app](../build/projects.md)
- [Track progress and results](../runs/track.md)
- [Technical reference](../reference/architecture.md)
