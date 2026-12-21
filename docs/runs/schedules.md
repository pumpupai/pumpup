---
title: "Schedule runs"
description: "Start runs automatically at set times."
featurebase_id: "4860710"
---

A schedule starts a new run at the times you choose, such as every weekday morning. Test the agent with a manual run first, since every scheduled run will work the same way.

The project owner can manage schedules.

## Add a schedule

Ask the project's **Assistant**, including your time zone:

```text
Review my inbox every weekday at 7am Pacific time.
```

Check the schedule in the agent's **Settings** tab under **Triggers**.

## Timing

Pump Up checks schedules every five minutes, so runs start within a few minutes of the scheduled time. If several scheduled times are missed during an outage, only one run starts.

## Change or pause a schedule

Ask **Assistant**, for example: `Pause the morning inbox review.` Pausing doesn't stop runs already in progress.

## A scheduled run didn't start

Check that the schedule is enabled and uses the right time zone. If you're out of credits, scheduled runs are skipped. See [Billing](../workspace/billing.md).
