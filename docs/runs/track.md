---
title: "Run history and status"
sidebarTitle: "Inspect a run"
description: "Find a run, check its status, and see the actions and files behind a result."
---

To check one run, open **Agents**, select **Full instructions and runs**, and open **Progress**. Select **Board** to see runs by step or **List** to scan them in a list. Select a run to open its history.

![HackerNews Scout progress board showing finished runs in Scan complete](../images/progress-board.jpg)

## Where to monitor workflows

| To find | Open |
| --- | --- |
| The last run and the next scheduled run | The project sidebar |
| Up to 5 active runs | **Working on** in the sidebar |
| Runs that failed today | **Suggested fixes** in the sidebar |
| Each agent's triggers, steps, and run counts | **Agents** |
| Recent runs and counts by status | The agent's **Overview** tab |
| Reports and files shared with the team | **Results** |
| Events across projects you can access | **Workspace menu** > **Logs**. Filter by agent, run, or date range. |

## Run statuses

| Status | Meaning | What to do |
| --- | --- | --- |
| **Running** | The agent is working or waiting for child runs. | [Check for unfinished child runs](../help/troubleshooting.md#a-run-shows-running-but-nothing-seems-to-be-happening). |
| **Waiting for input** | The agent needs an answer. | Select **Answer in Inbox** to [review the request](./inbox.md#open-and-answer-a-request). |
| **Done** | The run reached a final step. | Check **Output** and the [last step group](../build/workflows.md#step-groups-and-endings). If it was **Failed**, fix the cause and [start a new run](./start.md#start-a-run-manually). |
| **Stopped** | Someone stopped the run, or a connection expired. | Read the reason. [Reconnect the service](../connections/services.md#reconnect-a-service) or [resume the run](./stop-resume.md#resume-a-run). |
| **Error** | The agent could not continue. | [Find the error](../help/troubleshooting.md#a-run-stopped-or-failed-with-an-error) and fix it before you [resume](./stop-resume.md#resume-a-run). |

## Inspect a run

The header shows when and how the run started, its status, and the actions menu (`⋮`). Project owners can select **Discuss with Assistant** to ask about a decision.

1. Under **Progress**, expand a step to see its checklist and events in order.
2. If the agent started [parallel runs](./parallel-runs.md), open **Started runs** to check each one. On a child run, select **Started by** to return to its parent.
3. Compare **Input**, **Working context**, and **Output**. These appear on the right, or below the steps on a narrow screen.

| Section | Contents |
| --- | --- |
| **Input** | The text, data, and files that started the run |
| **Working context** | Data and files the agent used along the way |
| **Output** | Final values, reports, and files |

In this test run, expand **Request approval** to see what the agent asked. **Output** shows the decision and the note submitted earlier in the run.

![A completed test run with Request approval expanded and the decision Approved in Output](../images/approval-history.jpg)

## Open reports and Markdown files

Select a report or Markdown file in **Output** to open it in the viewer. If a download link has expired, reload the page.

## Browse published Results

Open **Results** to [find a published report or trace it back to a run](./results.md).

## See also

- [Reports](../build/reports.md)
- [Parallel runs](./parallel-runs.md)
- [Stop or resume a run](./stop-resume.md)
- [Answer requests in the Inbox](./inbox.md)
