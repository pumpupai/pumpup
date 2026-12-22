---
title: "Notifications and Slack"
description: "Choose which requests, notes, and errors you want to hear about. Send project alerts to Slack."
---

Open **Inbox** > **Requests** for decisions that need an answer. Open **Notifications** for notes you can read without replying. On Pump Up Cloud, you can also receive alerts by email, Slack, or web push.

## What triggers notifications

| Event | Who receives it | Where it appears |
| --- | --- | --- |
| An agent asks for approval or information | Project members | **Requests**, email, Slack, push, and an alert in the app |
| An agent sends a note | Project members | **Notifications**, email, Slack, push, and an alert in the app |
| An agent reports an error or a run stops or fails | Project members | Email, push, and an alert in the app |
| A member joins, a project is created or deleted, credits run low or run out, or a connection expires | Organization admins | Email |

Only project members receive personal alerts about runs. An organization admin must also belong to the project to receive them.

Pump Up sends the first email and push alert for a project immediately. It groups further alerts of the same type over the next 5 minutes into one summary. Slack and in-app alerts arrive separately as each event occurs.

## Read in-app notes

1. Open **Inbox** > **Notifications**.
2. Select a note to read it. Pump Up marks it as read.
3. Select **Open run** to check the run that sent it.

Select **Dismiss** to clear one note or **Dismiss all** to clear the list.

## Turn on push notifications

Push notifications can reach you when Pump Up is closed. Set them up on each device you use.

On an iPhone or iPad, open Pump Up in Safari first. Select **Share** > **Add to Home Screen**. Open Pump Up from the Home Screen before you continue.

1. Open **Workspace menu** > **Workspace settings** > **Preferences**.
2. Beside **Push on this device**, select **Enable**.
3. Allow notifications when your browser asks. If you blocked them earlier, allow them in the browser's site settings and try again.

Select a notification to open its request or run. To turn off push on this device, select **Disable** in **Preferences**. You can also use the bell in the **Inbox** to turn push on or off.

## Send checkpoints and notes to Slack

1. An organization admin opens **Workspace settings** > **Slack** and connects the Slack workspace.
2. A project owner opens **Project settings** > **Connections**. Under **Slack**, the owner selects the channels for requests and notes.

To let agents search messages or post as part of their work, [connect Slack for agents](../connections/services.md#connect-slack-for-agents).

## Manage email and push preferences

1. Open **Workspace menu** > **Workspace settings** > **Preferences**.
2. Select **Notification preferences**. Your preferences open in a new tab.
3. Choose which requests, notes, and errors to receive by email or push.

You can also use the link at the end of a notification email. Organization admins cannot turn off organization alerts.

## See also

- [Answer requests in the Inbox](../runs/inbox.md)
- [Team and access](./team.md)
- [Connect services](../connections/services.md)
