---
title: "Add files and context"
description: "Give agents files to use on every run and choose where to store shared values."
---

Use a context file for material an agent needs on more than one run, such as a style guide or a Python script. Choose who needs the file before you upload it.

| Who needs the file | Where to add it |
| --- | --- |
| All agents in the project | **Shared agent context** in project settings |
| One agent on every run | **Data** in the agent's settings |
| One run only | **Input files** when you [start a run](../runs/start.md#start-a-run-manually) |

Project owners can add and remove context files. Project members can view and download them.

## Upload a context file

1. For a shared file, open **Project settings** > **Settings** and find **Shared agent context**. For one agent, open **Agents** and select **Full instructions and runs** > **Settings**.
2. Under **Data** > **Context files**, select **Upload file** and choose the file. A file with the same name replaces the previous version.
3. Tell **Assistant** when the agent should use the file.

   ```text
   Follow outbound-playbook.pdf when you draft replies to LinkedIn prospects.
   ```

To remove a file, select the trash icon beside its name. You can also [attach a file in Assistant](./projects.md#share-files-with-assistant) and ask Assistant to save it for one agent or the whole project.

## Supported file types

Context files and run inputs can be up to **50 MB per file**.

| File type | Supported formats |
| --- | --- |
| Documents and spreadsheets | PDF, Word (`.docx`), Excel (`.xlsx`) |
| Text and data | Plain text, Markdown, CSV, JSON, YAML (`.yaml` or `.yml`), XML, Parquet |
| Images | JPEG, PNG, GIF, WebP |

Pump Up extracts text from documents and spreadsheets so agents can search them. Agents can also read PDFs and images directly.

## Metadata and scratch pad

Under **Data**, you can view two kinds of values.

- **Metadata** holds settings such as Slack channel IDs or report options. Ask Assistant to change a setting.
- **Scratch pad** appears in project settings. Agents use it to share small values, such as a count or the time of the last check. A project owner can ask Assistant to clear an old value.

Use [Tables](./tables.md) for a growing list of records, such as invoices the agent has checked.

## Passwords and API keys

Store passwords, tokens, and API keys in [Secrets](../connections/secrets.md). Keep them out of files, metadata, instructions, and chat messages.

## See also

- [Manage secrets](../connections/secrets.md)
- [Build and change an app](./projects.md)
- [Start a run](../runs/start.md)
