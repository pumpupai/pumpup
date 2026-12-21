---
title: "Agent workflows"
description: "The steps a run moves through."
featurebase_id: "6966567"
---

A workflow splits an agent's process into steps. On the agent's **Progress** board, each step is a column, so you can see where every run is.

For example, an inbox agent might have these steps:

| Step | What happens |
| --- | --- |
| Read inbox | Collect unread emails |
| Triage | Decide what needs a reply and draft replies |
| Apply decisions | Send approved replies |
| Complete | Publish a summary |

## View a workflow

Open **Agents**, select the agent, and open the **Instructions** tab.

## Requests and steps

An agent can ask for approval during any step. The run shows **Waiting for input** but stays in the same column until you answer.

## Change a workflow

The project owner can change workflows in **Assistant**:

```text
Add a step where I review all drafts together before any are sent.
```

If you remove a step that has runs in it, Assistant asks where those runs should go.
