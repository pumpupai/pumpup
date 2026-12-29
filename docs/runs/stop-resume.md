---
title: "Stop or resume a run"
description: "Stop work in progress, continue from the current step, or delete a run and its history."
---

Project members and owners can stop and resume runs. Both actions preserve the run history. Only project owners can delete runs.

## Stop a run

If a run started with the wrong input, stop it before the agent takes further action. You can stop a run with status **Running** or **Waiting for input**.

1. Open the run page.
2. Open the actions menu (`⋮`) in the header and select **Stop run**.
3. If needed, enter a **Reason**. Confirm to stop the run.

Stopping a run leaves completed actions in place. For example, a message the agent sent to Slack stays in the channel.

If the run is waiting for child runs, Pump Up stops those runs too. Other [child runs](./parallel-runs.md#stop-or-delete-a-parent-run) continue independently.

To stop several runs, ask **Assistant** to find them. Check the list before you confirm.

## Resume a run

You can resume a run with status **Stopped** or **Error**. For a **Done** run, [start a new run](./start.md#start-a-run-manually).

1. Fix the problem that stopped the run.
2. Open the actions menu (`⋮`) on the run page and select **Resume run**.
3. Use **Reason** to tell the agent what changed. For example, `I corrected the CRM field name. Try the update again.`
4. Confirm. The run continues from the current step.

The agent reads your note on its next turn. If a request was open when the run stopped, it returns to the **Inbox**.

### Automatic resume after reconnecting a service

If Pump Up stopped the run because a service lost access, ask an organization admin to [reconnect the service](../connections/services.md#reconnect-a-service). Once all the project's connections are active, Pump Up resumes affected runs automatically.

## Delete a run

> Deleting a run permanently removes its history, published results, and uploaded files. It also stops any active child runs the parent is waiting for.

Open the actions menu (`⋮`) on the run page. Select **Delete run** and confirm.

## See also

- [Track progress and results](./track.md)
- [Connect services](../connections/services.md)
- [Troubleshooting](../help/troubleshooting.md)
