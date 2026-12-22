---
title: "Manage secrets"
description: "Store an API key once and let Python scripts read it by name."
---

Use **Secrets** for credentials that scripts need to call an external service. An organization admin can add, rotate, or delete a secret. Workspace members can see its name and who last set it. The app hides the saved value from everyone.

> Scripts in **every project** in your organization can use every secret. You cannot limit a secret to one project. Use a key with only the permissions the job needs.

## Add a secret

1. Open **Workspace menu** > **Workspace settings** > **Secrets**.
2. Select **Add secret**.
3. Enter a **Name**, such as `ORDERS_API_KEY`. Start with a capital letter. Use only capital letters, digits, and underscores.
4. Enter the **Value** (8 to 4,096 characters).
5. Select **Add**.

Give **Assistant** the name of the secret when you describe the script.

```text
Call the Orders API using the ORDERS_API_KEY environment variable.
```

Never put the key itself in a chat message, instructions, or a context file.

## How secrets are protected

Pump Up encrypts saved values. It passes them to scripts as environment variables and [redacts them from command output](../reference/architecture.md#credentials-and-secret-scrubbing) before it reaches the model or logs.

## Rotate or delete a secret

Open **Workspace settings** > **Secrets**.

- To replace a value, select **Rotate**, enter the new value, and select **Rotate** again.
- To remove a secret, select **Delete** and confirm. Scripts that depend on it can no longer use it.

Changes take effect on the agent's next turn. Rotating or deleting a secret in Pump Up leaves the old key active with the provider. Revoke it there as well.

## See also

- [Connect services](./services.md)
- [Add files and context](../build/context.md)
