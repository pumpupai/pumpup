---
title: "Production checklist"
description: "Prepare a self-hosted instance for real accounts, credentials, and network access."
---

Use the [Docker guide](https://github.com/pumpupai/pumpup/tree/main/docker#production-hardening) for the commands and configuration that match your version. Complete these checks before you use the demo stack for production.

| Check | What to verify |
| --- | --- |
| Encryption | Back up the key the installer generated in `pumpup.yaml` separately from your database. |
| Accounts | Replace the demo login in `users.yaml`. Keep at least one admin. Restart the Pump Up container after changing users. |
| HTTPS | Configure Caddy or your existing proxy. Set the app and backend domains to the public HTTPS origin. Check that the proxy allows streaming responses. |
| Container permissions | Follow the Linux host instructions to run the app as a non-root user with access to the required directories and Docker socket. |
| Sandbox network | Apply the documented outbound firewall rules for sandbox containers. Review the optional gVisor setup for your host. |
| Recovery | Keep backups of the database, uploaded files, and configuration. Check that you can recover the encryption key needed to read stored credentials. |

After setup, [build a test app](../build/projects.md) before adding a [service connection](../connections/services.md). See [the sandbox reference](../reference/architecture.md#python-sandbox) for what agent scripts can read and write.
