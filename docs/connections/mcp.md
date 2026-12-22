---
title: "Custom MCP servers"
description: "Give agents access to tools outside the built-in directory through the Model Context Protocol."
---

You need an organization admin to connect the server and a project owner to give agents access. The server must have a public HTTPS endpoint. A server running only on your laptop at `localhost` won't work.

## Connect the server

1. Open **Workspace settings** > **MCP Connections** or the project's **Connections** page.
2. Select **Add connection** > **Add custom MCP server**.
3. Enter the public HTTPS address in **MCP server URL**.
4. Choose an **Authentication** method from the table below.
5. Select **Connect**.

| Method | What to do |
| --- | --- |
| **OAuth** | Sign in when Pump Up opens the provider's sign-in window. |
| **API key** | Enter the **Header name** and full **Header value**, including any prefix such as `Bearer`. Pump Up encrypts the value and hides it after you save it. |
| **No auth** | Use this if the server needs no authentication headers. |

## Give a project access

1. Open **Project settings** > **Connections** in the project that needs the tools.
2. If the server is missing, select **Add connection** and choose the server under **In this workspace**.
3. Tell Assistant which tools the agent should use. For example, ask it to look up an order by ID and summarize its shipping status without changing the order.
4. [Run one case manually](../runs/start.md#start-a-run-manually). Expand the step under **Progress** and check which tool the agent called and what it returned.

Every agent in the project can use the connection with the connected account's permissions. If a call fails, [check the project connection and account access](../help/troubleshooting.md#an-agent-cannot-access-a-connected-service).

If the service only offers a REST API, [use a Python script](./services.md#services-without-an-mcp-server).
