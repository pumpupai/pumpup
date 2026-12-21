---
title: "Agent instructions"
description: "The rules an agent follows on every run."
featurebase_id: "2100590"
---

An agent's instructions say what it does, what rules it follows, and when it must ask a person. Assistant writes them when it builds the agent, and they apply to every run.

For example, an inbox agent's instructions might say to prioritize customers, skip newsletters, and ask before sending any reply.

Instructions in the project's **Settings** apply to every agent in the project.

## View instructions

Open **Agents**, select the agent, and open the **Instructions** tab.

## Change instructions

The project owner can change instructions in **Assistant**:

```text
Ask for my approval before sending any reply that mentions a refund.
```

To fix a bad result, point Assistant at the run:

```text
In the last run, a delivery receipt was marked as needing a reply. Fix this.
```

Assistant explains what happened and suggests a change. Nothing changes until you approve.

## Instructions, files, or run input?

- **Instructions:** rules for every run.
- **[Files](context.md):** longer reference material, like a refund policy.
- **[Run input](../runs/start.md):** details for one run, like an order number.
