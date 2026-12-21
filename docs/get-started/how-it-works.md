---
title: "How Pump Up works"
description: "How projects, agents, runs, and requests fit together."
featurebase_id: "7239460"
---

## Projects and agents

A project contains the agents that run one company process, such as customer support, and the things they share, such as instructions, files, and connections to your tools. Each agent has its own instructions and a workflow, which is a list of steps like **Read inbox**, **Triage**, and **Apply decisions**.

You build and change a project by describing what you want in its **Assistant**. Assistant asks questions, shows you a plan, and builds the project once you approve it. It can also write scripts for steps that should run the same way every time.

## Runs

A run is one piece of work, such as one inbox review or one listing to assess. Each run has its own input, history, and output, so many runs can be in progress at once.

You can see an agent's runs on its **Progress** board, with a column for each workflow step. Open a run to see what the agent did and what it produced.

| Status | Meaning |
| --- | --- |
| Running | The agent is working |
| Waiting for input | The agent needs a person |
| Done | The run has finished |
| Stopped | Someone stopped it |
| Error | Something went wrong |

## Requests

When an agent needs a decision or missing information, it creates a request and the run pauses. The project's **Inbox** collects requests from all its agents. Once someone answers, the agent carries on.

## Parallel work

An agent can start runs of other agents in the same project. A watch-search agent, for example, can start one assessment run per listing, wait for all of them, and then build a shortlist. Each assessment has its own run you can open, and any decision it needs appears in the Inbox.

## Improving a project

Ask the project's **Assistant** to review a finished run:

```text
Review the last inbox review.
```

Assistant reads the run's history, explains what went wrong, and suggests changes. It only applies them after you approve.

Changes take effect immediately, including for runs already in progress.
