---
title: "Manage secrets"
description: "Store API keys for agents' scripts."
featurebase_id: "1997352"
---

Secrets store API keys and other credentials that scripts need, for services without an MCP connection.

Organization admins can add, replace, and delete secrets. Other members can see names but not values.

## Add a secret

1. Open **Settings → Secrets**.
2. Enter a name, such as `ORDERS_API_KEY`, and the value. Names use capital letters, numbers, and underscores.
3. Tell **Assistant** the secret's name when you describe the script.

Never paste a key into Assistant.

> **Warning:** Every secret is available to every run in the organization. You can't limit a secret to one project.

## Replace or delete a secret

Open **Settings → Secrets**. Deleting a secret in Pump Up doesn't revoke it, so revoke it with the provider too if needed.
