---
title: "Build and change an app"
description: "Describe a job to Assistant, review the plan, and change the app as you use it."
---

You build your app in a **project**. The project holds the agents, triggers, tables, forms, files, and connections for the job. You and your teammates share one **Assistant** conversation in the project.

Anyone in your organization can create a project. You become its first owner. Only [project owners](../workspace/team.md#roles-and-permissions) can change the setup.

## Create a project

1. Select **Build new project** (`+`) in the left sidebar. If you have no projects, Pump Up opens this page for you.
2. Describe the job and press **Enter**, or choose a [skill](../examples/skills.md) under **Start from a skill**. Include what starts the work, which tools to use, and what you want to review.

   ```text
   Every Friday, review this week's customer calls in Granola.
   Group requests by feature and link each one to the original call.
   Keep a table of requests and publish a report showing which features
   more than one customer asked for.
   ```

3. Answer any questions from **Assistant**. Check which accounts Assistant adds to the project. If a service is missing, [connect it](../connections/services.md).
4. Review the plan and ask for any changes. When you approve the plan, Assistant sets up the agents and any scripts, tables, forms, and schedules they need.

## Navigate the app

Use the sidebar to switch between pages in the current project.

| Page | What you can do |
| --- | --- |
| **Assistant** | Discuss the project and review past runs with your team |
| **Inbox** | Answer **Requests** and read notes under **Notifications** |
| **Agents** | Check each agent's instructions, triggers, steps, and runs |
| **Results** | Open reports and files that agents published |
| **Tables** | Browse records that agents share across runs |
| **Forms** | Submit a form or share a public link |
| **Triggers** | Check schedules and webhooks |

Select **Project settings** (the gear beside the project name). Open **Settings** to manage the team, shared instructions, files, metadata, and scratch pad. Open **Connections** to manage services and Slack channels.

On a phone, use the bottom bar for **Assistant**, **Inbox**, **Agents**, **Results**, and **Tables**. Select **More** for the other pages.

Drag project icons in the left sidebar to change their order. Owners can right-click an icon to open **Settings** or delete the project.

## Keep records between runs

Ask Assistant to [create a table](./tables.md) for records the agent needs on later runs. For example, an agent that checks invoices can look up each invoice number before it sends a reminder.

## Improve and change a workflow

A project owner can ask Assistant to change the agents' rules or the app itself. For example, if one customer asked for a feature on three calls, open the report's run and select **Discuss with Assistant**.

```text
Why did the report count three customers for this feature?
Count each company once per feature. Keep all three call links in the table.
```

| Where you are | What to select |
| --- | --- |
| A run or Inbox item | **Discuss with Assistant** to review what happened |
| The sidebar, if a run failed today | **Fix with Assistant** under **Suggested fixes** |
| **Agents**, **Forms**, or **Triggers** | **Edit with Assistant** |
| An agent's page | **Improve in Chat** |

Assistant can apply small edits directly. For a redesign, review the plan and approve it before Assistant makes the changes.

> Changes also affect active runs. The agent uses the new instructions on its next turn.

## Share files with Assistant

Select the paperclip in **Assistant** to attach up to 10 files per message. You can attach PDFs, JPEG, PNG, GIF, WebP, plain text, Markdown, CSV, JSON, YAML, or XML files.

A chat attachment stays in the conversation. To let an agent use it on every run, ask Assistant to save it as a [context file](./context.md).

```text
Save scoring-rubric.md with the lead review agent. Use it to score each new lead.
```

When Assistant summarizes older messages in a long conversation, it loses access to their attachments. Attach the file again if Assistant needs to read it.

## Rename or delete

Only owners can rename or delete projects and agents.

For a project, open **Project settings** > **Settings**. For an agent, open **Agents**, select **Full instructions and runs**, then **Settings**.

- To rename the project or agent, edit **Name** and select **Save**.
- To delete it, go to **Danger zone** and select **Delete agent** or **Delete project**.

> Deletion is permanent. Deleting an agent removes its runs and event history. Deleting a project also removes all its agents, forms, and tables.

## See also

- [Agent instructions](./instructions.md)
- [Agent workflows](./workflows.md)
- [Tables](./tables.md)
- [Reports](./reports.md)
- [Python scripts and sandbox](./python-sandbox.md)
- [Add files and context](./context.md)
