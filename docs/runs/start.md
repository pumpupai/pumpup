---
title: "Start a run"
description: "Start work manually, from a form, from a webhook, on a schedule, or from another agent."
featurebase_id: "4062141"
---

A run is one piece of work, like one inbox review or one lead to research. You can start runs yourself, but most ongoing work starts automatically.

| Method | Use it when |
| --- | --- |
| [Manual](#start-a-run-manually) | You want a run now, or you're testing |
| [Form](#start-from-a-form) | Your team starts the same kind of work often, with the same details |
| [Webhook](#start-from-a-webhook) | An event in another system should start the work |
| [Schedule](#start-on-a-schedule) | The work repeats at set times |
| [Another agent](#start-from-another-agent) | One agent splits work into many runs |

Project members and owners can start runs.

## Start a run manually

1. Open **Agents** and select the agent.
2. Select **Create manual run**.
3. Enter a **Run name**. Add any details for this run in **Input text**, **Input data**, or **Input files**.
4. Select **Create run**.

You can also ask the project's **Assistant** to start a run.

## Start from a form

A form asks for the details an agent needs, such as an expense's amount, date and receipt.

1. Open **Forms** in the project.
2. Select the form, fill it in, and add anything else in **Anything else?**.
3. Select **Submit**. The new run opens.

Turn on **Submit another** to stay on the form and enter the next one. To add or change a form, ask the project's **Assistant**, for example:

```text
Add a form for expense claims: amount, date, category and a receipt.
```

### Share a form with a public link

A public link lets people outside your organization fill in a form without signing in, such as customers sending an intake request. Only the project owner can turn it on.

1. Open **Forms** in the project.
2. On the form's card, turn on **Make public**.
3. Select the copy button to copy the link, or select **Go to form** to open it.

Each submit starts a run, and the run page says it came from a public form. The page shows your organization's name and the form, but not the project or agent. To stop the link, turn off **Make public**. The link stops working, and turning it on again makes a new link.

## Start from a webhook

Another system can start a run by calling the agent's webhook, for example once for each new signup. The project owner turns the webhook on in the agent's **Settings** tab under **Triggers**, then copies its URL. See the [webhook reference](../reference/webhooks.md).

## Start on a schedule

Ask the project's **Assistant**:

```text
Review my inbox every weekday at 7am Pacific time.
```

See [Schedule runs](schedules.md).

## Start from another agent

An agent can start runs of other agents in the same project, such as one assessment run per listing. Each run has its own result. Describe this in **Assistant** when you build the project.
