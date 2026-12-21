---
title: "Troubleshooting"
description: "Fixes for common problems."
featurebase_id: "4087740"
---

Start by opening the run and reading its status and latest **Progress** entries.

## I can't see a project

Ask the project owner to add you in the project's **Settings**, under **Team**. If the owner has left, an org admin can take the project over in **Settings → Projects**.

## The Assistant won't change my project

Only an owner of the project can change it. Ask an owner to make the change or to make you an owner.

## A run is waiting

It needs an answer. Open the project's **Inbox**.

## A run is running but nothing is happening

Check **Started runs**. The run may be waiting for runs it started, and one of those may need an answer in the Inbox.

## A run stopped or failed

Read its last progress entries, fix the problem, then select **Resume run** from the actions menu.

## The agent can't use a service

Check that the service is connected in **Settings → MCP Connections** and listed on the project's **Connections** page. Then check that the connected account can see the records the agent needs.

## A run won't start

Check **Settings → Plan**. You may be out of credits or have a failed payment.

## An upload fails

Check the [supported files](../build/context.md#supported-files).

## A webhook creates duplicate runs

Send the same event id when retrying an event: the `Idempotency-Key` header with an API key, or the event id header you set for the webhook. See [webhooks](../reference/webhooks.md#avoid-duplicate-runs).

## Still stuck?

Send a report through [Feedback](https://feedback.pumpup.com/) with a link to the run.
