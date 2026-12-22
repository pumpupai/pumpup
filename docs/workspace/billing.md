---
title: "Billing and credits"
description: "Check your Pump Up Cloud plan, credit balance, and invoices. See when billing prevents new runs."
---

Each Pump Up Cloud plan includes monthly credits. Runs use credits based on how much work the AI model does. Conversations with **Assistant** do not use credits.

Only organization admins can manage billing. The billing portal lists current prices and credit allowances.

## View your plan, balance, and invoices

1. Open **Workspace menu** > **Workspace settings**.
2. Under **Billing**, select **Manage billing**. The portal opens in a new tab.

Admins receive an email when credits run low or run out. If billing blocks new runs, a banner in Pump Up links to **Manage billing**.

## When new runs are blocked

| Billing status | What happens to new runs |
| --- | --- |
| Any plan with credits left and payments up to date | Runs start as usual. |
| Free plan with no credits left | Runs cannot start until you receive more credits or upgrade. |
| Paid plan with no credits left | Runs continue. You pay for extra usage at your plan's overage rate. |
| Failed payment on any plan | Runs cannot start until the payment succeeds. |

When credits run out, runs already in progress can finish. While new runs are blocked, Pump Up skips scheduled runs and webhook requests return `402 Payment Required`.

## Change your plan

Open **Workspace settings** > **Manage billing** and choose a plan in the portal. Upgrades take effect immediately. Downgrades take effect at the end of the billing period.

## See also

- [Schedule runs](../runs/schedules.md)
- [Start runs from a webhook](../reference/webhooks.md)
- [Team and access](./team.md)
