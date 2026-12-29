---
title: "Agent instructions"
description: "Set rules for all agents in a project or for one agent."
---

Instructions tell an agent what to do on each run. They can specify which tools to use, what to record, and when to ask for approval. **Assistant** writes the first set of instructions when it builds the workflow.

## View instructions

Open **Agents** in the sidebar.

| To see | Select |
| --- | --- |
| Rules for the whole project, such as a refund policy | **Instructions shared by all agents** |
| Rules for one agent, such as how to score a lead | **Full instructions and runs** on the agent's card, then **Instructions** |

You can also view shared instructions in **Project settings** > **Settings**, under **Shared agent context**.

## Update instructions

The instructions are read-only on these pages. A project owner can ask **Assistant** to change them.

```text
Ask for approval before sending an email to an enterprise customer.
```

To correct a mistake, open the run and select **Discuss with Assistant**. Explain which decision was wrong.

```text
This morning's report counted our test accounts as customers who stopped during setup.
Exclude accounts with an @acme.com email address.
```

Check the updated rule on the **Instructions** tab. Active runs use it on the agent's next turn.

## Where to put information

| Use | For | Example |
| --- | --- | --- |
| **Instructions** | A rule for every run | Ask for approval before issuing a refund over $250. |
| [Context files](./context.md) | Reference documents and scripts | A refund policy or a script to calculate the refund |
| [Run input](../runs/start.md) | Details for one case | The order number and amount to refund |

## See also

- [Agent workflows](./workflows.md)
- [Add files and context](./context.md)
- [Build and change an app](./projects.md)
