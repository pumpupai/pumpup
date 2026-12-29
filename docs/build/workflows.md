---
title: "Agent workflows"
description: "See which steps an agent can take and how to tell whether a run succeeded."
---

A workflow defines the steps an agent can take and which steps can follow each one. The agent uses its [instructions](./instructions.md) to decide what to do within a step. On the **Progress** board, each column shows the runs currently at that step.

For example, an agent that checks product usage might follow these steps.

| Step | Group | What the agent does |
| --- | --- | --- |
| **Fetch events** | Ready | Query PostHog for accounts that started setup in the last 24 hours |
| **Investigate** | In progress | Check each inactive account in a separate run |
| **Alert & report** | In progress | Save the findings in **Tables** and ask the team to approve new Slack alerts |
| **Complete** | Complete | Summarize the findings and record which alerts the agent sent |
| **Failed** | Failed | Record why the agent could not finish the job |

A step can have its own instructions and a checklist. The agent marks items as it works. The checklist guides the agent but does not prevent it from moving to another step.

## View an agent's steps

1. Open **Agents**. Each card shows the steps in order and the number of runs at each step.
2. Hover over a step to see its checklist. Select the step to open that column on the **Progress** board.
3. To see the full workflow, return to the card and select **Full instructions and runs** > **Instructions**. Under **Workflow**, check who owns each step, what to do, and which steps can follow it.

![HackerNews Scout agent card with its schedule, workflow steps, and Full instructions and runs link](../images/agent-workflow.jpg)

## Step groups and endings

A step belongs to **Ready**, **In progress**, **Complete**, or **Failed**. A step with no next step ends the run.

Both endings give the run the status **Done**. Check the group of the last step to see the outcome.

| Last step group | Outcome |
| --- | --- |
| **Complete** | The agent finished the job successfully. |
| **Failed** | The workflow ended without achieving its goal. |

A run with status **Error** stopped before it could finish. You can [resume it](../runs/stop-resume.md#resume-a-run) after you fix the problem.

## When a step needs approval or information

An agent can ask a question during any step. The run stays in its column and shows **Waiting for input**. When a teammate answers in the **Inbox**, the run returns to **Running**.

## Change steps

Only project owners can change steps. Open **Assistant** or select **Improve in Chat** on the agent's page.

```text
Add a Verification step between Investigate and Alert & report.
Check whether we already sent an alert for this account today.
```

Review the new sequence before you approve it. If you remove a step that has active runs, choose where those runs should continue when Assistant asks.

## See also

- [Agent instructions](./instructions.md)
- [Track progress and results](../runs/track.md)
- [Answer requests in the Inbox](../runs/inbox.md)
