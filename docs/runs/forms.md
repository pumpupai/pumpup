---
title: "Forms"
description: "Start a run when someone submits a form in Pump Up, through a public link, or on your website."
---

A form collects the details an agent needs to start work. For example, a demo request form can collect a prospect's email address, company size, and region. Each submission starts a separate run.

## Create or edit a form

Only project owners can create, change, or delete forms.

1. Open **Forms** and select **Edit with Assistant**.
2. Name the agent that should run and describe the fields you need.

   ```text
   Create a demo request form for the Demo Router agent.
   Require a name, work email, number of employees, and region.
   Let people choose US, EU, or APAC. Add an optional notes field.
   ```

3. Check the fields and the agent, then approve the form.

| Input | Field types |
| --- | --- |
| Text | Short text, long text |
| Numbers | Number, slider |
| Choices | Single select, multi-select, switch |
| Dates and times | Date, time, date and time |
| Files | Upload, up to 50 MB per file |

## Submit a form inside Pump Up

Project members and owners can submit forms.

1. Open **Forms** and select a form.
2. Complete the required fields. Use **Anything else?** for extra details.
3. Select **Submit**. Pump Up starts a run and opens its page.

To enter several submissions, turn on **Submit another** before you submit. Pump Up clears the form after each submission and shows a link to the new run.

## Share a form with a public link

Only project owners can turn on a public link. Anyone with the link can submit the form without signing in. Visitors see the form and your organization's name. Project and agent names stay private.

1. Open **Forms** and select the form.
2. Select **Share** at the top right.
3. Turn on **Public link**.
4. Copy the URL or open it in a new tab.

Pump Up checks for bots and limits submissions per link. The run page shows **from a public form**. The agent receives the answers as data from an outside user.

> Turning off **Public link** disables the URL permanently. If you turn it on again, share the new URL and update any embedded forms.

## Embed a public form on your site

Turn on **Public link** and copy the URL. Replace the `src` value in this example with that URL.

```html
<iframe
  src="https://app.pumpup.com/public/f/<your-form-token>"
  width="100%"
  height="680"
  style="border: 0;"
></iframe>
```

## See also

- [Start a run](./start.md)
- [Track progress and results](./track.md)
- [Add files and context](../build/context.md)
