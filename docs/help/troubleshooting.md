---
title: "Troubleshooting"
description: "Find out why a project is missing, a run stopped, or a notification did not arrive."
---

If a run stops, open its page. Read the status at the top and expand the last step under **Progress**. The latest event often tells you what to check next.

## I cannot see a project

Ask a project owner to [add you to the project](../workspace/team.md#add-someone-to-a-project). Organization membership alone does not give you access.

If the owners are unavailable, an organization admin can open **Workspace settings** > **Projects** and select **Make me owner**.

## Assistant refuses to change my project

Check your role under **Project settings** > **Settings** > **Team**. Members can review runs and answer requests. Only owners can change the setup. Ask an owner to make the change or turn on **Owner** in your row.

## A run is paused with status Waiting for input

Select **Answer in Inbox** on the run page or open **Inbox** > **Requests**. [Answer the request](../runs/inbox.md) to continue the run.

## A run shows Running, but nothing seems to be happening

Check **Started runs**. The parent run may be waiting for a child run. Open any child that shows **Waiting for input** and answer its request.

## A run stopped or failed with an error

1. Check the reason on the run page. If it mentions an expired connection, follow the [connection checks](#an-agent-cannot-access-a-connected-service) below.
2. A project owner can select **Discuss with Assistant** to review the last step. For failures today, the owner can also select **Fix with Assistant** under **Suggested fixes** in the sidebar.
3. Once you fix the problem, open the actions menu (`⋮`) and select **Resume run**. Add a note if the agent needs to know what changed.

If the run shows **Done** but ended on a **Failed** step, [start a new run](../runs/start.md#start-a-run-manually) after you fix the problem.

## An agent cannot access a connected service

1. Open **Project settings** > **Connections**. If the account is missing, ask a project owner to [add the connection](../connections/services.md#add-a-workspace-connection-to-a-project).
2. If you see **Reconnect needed**, ask an organization admin to [reconnect the service](../connections/services.md#reconnect-a-service). Affected runs resume when all the project's connections are active.
3. Check that the connected account can read or change the records the agent needs.

## New runs will not start

On Pump Up Cloud, ask an organization admin to open **Workspace settings** > **Manage billing**. Check for a failed payment or a Free plan with no credits left. See [Billing and credits](../workspace/billing.md).

If only [scheduled runs](../runs/schedules.md#why-a-scheduled-run-might-be-skipped) are missing, check for a paused schedule, an incorrect time zone, or an expired connection.

## A file upload fails

For context files and run inputs, check the [file type](../build/context.md#supported-file-types) and the **50 MB** limit per file.

**Assistant** accepts up to 10 PDFs, images, or text files per message. Upload Word, Excel, and Parquet files as context files or run inputs.

## I am not receiving notifications

1. Check that you belong to the project.
2. Open **Workspace settings** > **Preferences** > **Notification preferences**. Check which alerts you selected.
3. For push alerts, check **Push on this device** and the browser's notification permissions. On iPhone and iPad, [add Pump Up to your Home Screen](../workspace/notifications.md#turn-on-push-notifications) first.

## A webhook is creating duplicate runs

Use a different ID for each event and keep the same ID for every retry. Check the header for your authentication mode.

| Mode | Header |
| --- | --- |
| **API key** | `Idempotency-Key` |
| **No key** or **HMAC** | The header configured in **Event id header** on the webhook card |
| **Standard Webhooks** | `webhook-id` or `svix-id` |

See [Avoid duplicate runs](../reference/webhooks.md#avoid-duplicate-runs).

## Still stuck?

Select **Workspace menu** > **Feedback** or open [GitHub Discussions](https://github.com/pumpupai/pumpup/discussions). Include a link to the affected run.
