---
title: "Built-in connections"
description: "Connect an account to your workspace, then choose which projects can use it."
---

A connection lets agents use an external service. For example, an agent can check setup events in PostHog using the permissions of the connected account.

An organization admin connects the service to the workspace. A project owner adds the connection to a project. Every agent in that project can then use it.

## Add a workspace connection to a project

If the account is already connected, a project owner can add it without signing in again.

1. Open **Project settings** > **Connections**.
2. Select **Add connection**.
3. Under **In this workspace**, select the account you want the agents to use.

You can also ask **Assistant** to add an existing connection. When Assistant sets up a project, check which accounts it selects.

## Connect a built-in service

Only organization admins can connect a new service. Choose an account with only the permissions the job needs.

1. Open **Workspace menu** > **Workspace settings** > **MCP Connections**.
2. Select **Add connection**.
3. Under **Connect a new service**, search for the service and select it.
4. Sign in and approve access.

To connect the service and add it to a project in one step, start from **Project settings** > **Connections** in a project you own.

## Connect a custom MCP server

For a service outside the directory, an organization admin can [connect a custom MCP server](./mcp.md) using its public HTTPS address. A project owner chooses which projects can use it.

## Connect Slack for agents

To let agents read channels and threads, search messages, and post updates, connect **Slack** from the directory and add it to your project. Agents use the permissions of the person who connected Slack. Posts appear under that person's name. Assistant cannot read Slack directly.

For alerts about requests and notes, [set up Slack notifications](../workspace/notifications.md#send-checkpoints-and-notes-to-slack).

### Use your own Slack app

[Slack limits some apps](https://docs.slack.dev/reference/methods/conversations.history/) to 15 messages per request for channel history. If this slows down a review, you can use an internal Slack app.

> The token below replaces the Slack connection token for agents. Every project in your organization can use it.

1. [Create a Slack app](https://api.slack.com/apps) in your workspace.
2. Under **OAuth & Permissions** > **User Token Scopes**, add the scopes listed below.
3. Select **Install to Workspace** and copy the **User OAuth Token**.
4. Ask an organization admin to save the token in **Workspace settings** > **Secrets** as `SLACKCLI_TOKEN`.

| Access | User token scopes |
| --- | --- |
| Channels | `channels:history`, `channels:read`, `groups:history`, `groups:read` |
| Direct messages | `im:history`, `im:read`, `im:write`, `mpim:history`, `mpim:read` |
| Posts and search | `chat:write`, `search:read` |
| People | `users:read`, `users:read.email` |

## Services without an MCP server

If a service offers a REST API, Assistant can write a Python script to call it. Store the API key in [Secrets](./secrets.md). Give Assistant only the secret's name.

## Reconnect a service

If a service rejects a connection, Pump Up shows **Reconnect needed** and alerts organization admins. Affected runs show **Stopped**. Pump Up skips scheduled runs for that project while the connection is unavailable.

An organization admin can restore access.

1. Open the project's **Connections** page or **Workspace settings** > **MCP Connections**.
2. Select the reconnect button on the affected connection.
3. For OAuth, sign in again. For an API key, enter the new **Header name** and **Header value**.

When all the project's connections are active, Pump Up resumes the runs it stopped for this reason.

If the connection is active but a tool call still fails, [check the connected account’s permissions](../help/troubleshooting.md#an-agent-cannot-access-a-connected-service).

## Remove a connection

- To remove access from one project, a project owner opens **Project settings** > **Connections** and selects `×` on the connection.
- To disconnect a service from the workspace, remove it from every project that uses it. An organization admin can then disconnect it in **Workspace settings** > **MCP Connections**.

Removing a connection leaves the token active. Revoke it in the external service if you no longer need it.

## See also

- [Manage secrets](./secrets.md)
- [Notifications and Slack](../workspace/notifications.md)
- [Stop or resume a run](../runs/stop-resume.md)
