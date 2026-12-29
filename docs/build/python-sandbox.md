---
title: "Python scripts and sandbox"
description: "Use Python to apply a formula, process files, query data, or call an API."
---

Use a script when a step follows a fixed rule. For example, an agent can use the same formula to score each lead, then explain why a lead deserves a call.

## How workflows use code

**Assistant** can write a script and save it with an agent. It can also copy a script from an enabled [skill](../workspace/skills.md).

| Task | Example |
| --- | --- |
| Call an API | Look up an order in an internal system that has no MCP server |
| Process files | Extract invoice numbers from PDFs and match them to a spreadsheet |
| Analyze data | Query [tables](./tables.md) with SQL and chart the results in a [report](./reports.md) |
| Apply a rule | Calculate a due date or check the format of an account ID |

## Keep credentials safe in scripts

1. Ask an organization admin to store the API key in **Workspace settings** > **Secrets**.
2. Give Assistant the secret's name, such as `ORDERS_API_KEY`. Keep the value out of chat, instructions, and context files.

Pump Up makes organization secrets available to scripts as environment variables. It redacts secret values from command output. See [Manage secrets](../connections/secrets.md) for who can use them.

## Isolation and safety

Pump Up starts a fresh Linux sandbox for each command and removes it when the command ends. Scripts can read the agent's files and earlier outputs but cannot overwrite them. They can still call external services with the credentials you supply.

See the [technical reference](../reference/architecture.md#python-sandbox) for installed packages, file access, and time limits.

## See also

- [Manage secrets](../connections/secrets.md)
- [Tables](./tables.md)
- [Reports](./reports.md)
- [Technical reference](../reference/architecture.md)
