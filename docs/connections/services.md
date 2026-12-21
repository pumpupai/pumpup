---
title: "Connect services"
description: "Let agents read from and act in the tools you already use."
featurebase_id: "7902187"
---

Connections let agents work in your tools, like Gmail, Notion, Linear, or Stripe. Any service with an MCP server can be connected.

A connection belongs to the workspace. An organization admin connects a service once, and each project that needs it adds it. The project's **Connections** page does both.

## Connect a new service

Only organization admins can do this.

1. Open the project's **Connections** page.
2. Select **Add connection**.
3. Pick a service under **Connect a new service**, or select **Add custom MCP server** and enter its URL.
4. Sign in and allow access in the window that opens.

The connection is added to the project when you allow access.

Agents act as the account you sign in with, so use an account with only the access they need.

To connect a service without adding it to a project, use **Settings → MCP Connections → Add connection**.

## Add a connected service to a project

The project's owner can do this.

1. Open the project's **Connections** page.
2. Select **Add connection**.
3. Pick the service under **In this workspace**.

You can also ask the project's **Assistant**: `Add the Gmail connection to this project.` When Assistant builds a new project, it adds the connections the job needs.

## Slack

Agents read channels and threads, search messages, and post in Slack. Connect Slack as above and add it to the project. The Assistant can't read Slack itself; only the project's agents can.

Agents act as the person who connected Slack. They see only the channels that person is in, and their messages post under that person's name.

Slack returns at most 15 messages per request to apps outside its Marketplace, so large channels read slowly. To remove this limit, use your own Slack app:

1. At [api.slack.com/apps](https://api.slack.com/apps), create an app in your workspace.
2. Under **OAuth & Permissions → User Token Scopes**, add `channels:history`, `channels:read`, `groups:history`, `groups:read`, `im:history`, `im:read`, `im:write`, `mpim:history`, `mpim:read`, `chat:write`, `search:read`, `users:read`, and `users:read.email`.
3. Select **Install to Workspace** and copy the **User OAuth Token**.
4. In **Settings → Secrets**, add it as `SLACKCLI_TOKEN`.

Agents then use this token instead of the Slack connection. Like every secret, it reaches every project in the organization, with or without the Slack connection.

> This page is about agents working in Slack. To get approval requests in Slack, see [Notifications](../workspace/notifications.md).

## Services without an MCP server

If a service only has an API, Assistant can write a script to call it. Store the API key in [Secrets](secrets.md).

## Reconnect a service

If a connection expires, the project's **Connections** page shows a warning. An admin can reconnect it there or in **Settings → MCP Connections**.

## Remove a connection

The project's owner removes it from the project on the project's **Connections** page. To remove it from the workspace, remove it from each project that uses it first. Then an admin can remove it in **Settings → MCP Connections**. This doesn't revoke access in the service itself.
