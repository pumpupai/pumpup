---
title: "Build and change a project"
description: "Create a project in Assistant and change it as the job changes."
featurebase_id: "4806420"
---

You build a project by describing the job in its **Assistant**. Anyone in your organization can create a project. Only the project's owners can change it.

## Create a project

1. Select **Build new project**.
2. Enter a **Name** and describe the job in **What should this project do?**
3. Select **Build project**. Assistant opens.
4. Answer Assistant's questions. Assistant then shows a plan for the project.
5. Ask for changes, then approve the plan. Assistant builds the project.

If the job needs a service that isn't connected yet, Assistant tells you. See [Connect services](../connections/services.md).

To start from one of the [company skills](https://github.com/pumpupai/awesome-company-skills), describe the skill's job in step 2.

## See what Assistant built

- An agent's **Instructions** tab shows its instructions and workflow.
- An agent's **Settings** tab shows its files and triggers.
- The project's **Settings** shows instructions and files shared by all agents.
- The project's **Connections** page shows the services its agents can use.

You can also ask Assistant, for example: `What does each agent do?`

## Keep records in tables

A project can keep records in tables, for example every listing its agents have checked. Each row is one record, and every agent of the project can add, change, and find rows, and work out totals and counts over them. So a run can skip a listing that an earlier run already handled. In the project's chat you can also ask for totals, for example how many listings were approved per brand.

Ask Assistant to add a table, for example: `Keep a table of the listings you have checked.` Only the project's owners can add, change, clear, or delete a table.

The project's **Tables** page shows each table's rows, newest first. Pick a table at the top. You can't edit rows on the page.

## Change a project

Tell Assistant what to change:

```text
Archive newsletters after reviewing them.
```

If a run went wrong, point Assistant at it:

```text
In this morning's review, the agent drafted a reply to a receipt. Find out why.
```

Assistant explains the cause and suggests a fix. It only changes the project after you approve.

> **Warning:** Changes apply straight away, including to runs already in progress.

## Share files with Assistant

Select the paperclip in the message box to send files with your message, for example a spec or a screenshot. Assistant reads PDFs, images, and text files (Markdown, CSV, JSON, YAML, XML), up to 10 files per message.

The files are for Assistant only; the project's runs don't see them. To keep one for the agents, ask Assistant to save it to the project or to an agent, for example: `Save spec.md to the project's files.`

Assistant forgets the files once a long chat summarizes its older messages. Send a file again if you need it later.

## Delete an agent or project

- To delete an agent, open its **Settings** tab and select **Delete agent**.
- To delete a project, open the project's **Settings** and select **Delete project**.

Deleting removes all of its runs and history permanently.
