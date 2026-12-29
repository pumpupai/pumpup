---
title: "Connect a webhook"
description: "Start a run when another service sends an event, such as a new signup or a support ticket."
---

A project owner can enable one inbound webhook per agent. First [run the agent manually](../runs/start.md#start-a-run-manually) with a sample event in **Input data**. Check that the agent can read the fields it needs.

## Connect the sending service

1. Open **Triggers** > **Webhooks**. Select **Add webhook** and choose the agent.
2. Choose an [authentication method](../reference/webhooks.md#configure-authentication) the sending service supports. Save the settings.
3. Copy the webhook URL into the sending service. Keep it private. Turning the webhook off invalidates the URL.
4. Configure the service to send a JSON object in an HTTP `POST`. Use a unique event ID for each event and [reuse it on retries](../reference/webhooks.md#avoid-duplicate-runs).

## Check the first delivery

Send one test event with sample data. A successful request returns `201 Created` and a run ID. Open **Agents** > **Full instructions and runs** > **Overview** and select the run. Compare **Input** with the event you sent.

If the service reports an error, [check the response code](../reference/webhooks.md#rate-limits-and-error-codes). If one event starts several runs, [check the event ID header](../help/troubleshooting.md#a-webhook-is-creating-duplicate-runs).
