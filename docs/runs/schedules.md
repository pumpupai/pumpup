---
title: "Schedule runs"
description: "Set the days, time, and time zone for recurring runs. Check why a run did not start."
---

Use a schedule for work that repeats, such as checking PostHog every six hours or preparing a daily report. Only project owners can add, change, pause, or remove a schedule.

## Add a schedule

1. [Start a manual run](./start.md#start-a-run-manually) to check the agent's instructions and output.
2. Open **Triggers**. Under **Schedules**, select **Edit with Assistant**.
3. Give **Assistant** the agent's name, how often it should run, the time zone, and any input it needs.

   ```text
   Run the setup check every day at 2 AM, 8 AM, 2 PM, and 8 PM Pacific time.
   ```

4. Review the schedule and approve it.

Check active and paused schedules under **Triggers** > **Schedules** or on the agent's **Settings** tab under **Triggers**. The project sidebar shows when the next run is due.

![Schedules for HackerNews Scout and Reddit Scout on the Triggers page](../images/triggers.jpg)

To skip items the agent checked earlier, ask it to record their IDs in a [table](../build/tables.md). For a search by date, save the time of the last check in the [scratch pad](../build/context.md#metadata-and-scratch-pad).

## How schedule timing works

Pump Up checks schedules every **5 minutes**. A run may start a few minutes after the time you set. This is why the time in the app says “around.”

A schedule that repeats more often than every 5 minutes starts only one run per check. If Pump Up was offline for several scheduled runs, it starts one run when it returns.

## Change or pause a schedule

Ask Assistant to change the time or time zone, pause the schedule, or remove it. Pausing a schedule leaves current runs in progress.

```text
Pause the setup check. Keep the daily report on its current schedule.
```

## Why a scheduled run might be skipped

| Check | What to do |
| --- | --- |
| Schedule | Open **Triggers** > **Schedules**. Check the time zone and make sure the schedule is active. |
| Billing | Ask an admin to check for a failed payment or a Free plan with [no credits left](../workspace/billing.md). |
| Connections | Ask an admin to [reconnect any expired service](../connections/services.md#reconnect-a-service) in the project. |

Pump Up skips runs blocked by billing or an expired connection. It does not queue them for later. If a manual run also fails to start, [check what is blocking new runs](../help/troubleshooting.md#new-runs-will-not-start).

## See also

- [Start a run](./start.md)
- [Build and change an app](../build/projects.md)
- [Billing and credits](../workspace/billing.md)
