---
title: "Cloud or self-hosted?"
description: "Choose who runs Pump Up, manages accounts, and supplies model access."
---

Both options let you describe a job, run agents, answer requests in the Inbox, and review results.

| Area | Pump Up Cloud | Self-hosted |
| --- | --- | --- |
| Setup | [Sign in with Google Workspace](https://app.pumpup.com) | [Start the Docker Compose stack](./docker.md) |
| Infrastructure | Pump Up manages a separate instance for your organization | You run the server and MongoDB and manage storage, backups, and upgrades |
| Model access | [Workspace credits](../workspace/billing.md) | Your own provider credentials or a local model |
| Users | [Invite teammates](../workspace/team.md) in the app | Define users and roles in `pumpup/users.yaml` |
| Notifications | Inbox, email, Slack, and web push | Inbox requests and notes |

Before you deploy a self-hosted instance, review the [production checklist](./production.md) and the [terms for production use](https://github.com/pumpupai/pumpup/blob/main/LICENSE).
