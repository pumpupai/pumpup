---
title: "Build your first agent"
description: "Build an inbox assistant that drafts replies and waits for your approval before sending."
featurebase_id: "9784639"
---

In this guide, you'll build a project that reads your unread Gmail, picks out emails that need a reply, and drafts replies for you to approve.

## Before you begin

Gmail must be connected to your workspace, which only an organization admin can do. If you're not an admin, ask one to help with step 3.

## Steps

1. **Create the project.** Select **Build new project**, or open Pump Up for the first time. Describe the job in the box:

   ```text
   Go through my unread Gmail, tell me which emails need a reply, and draft replies for me to approve before anything is sent.
   ```

   Press **Enter**. The project's **Assistant** opens. (You can also select the **Inbox assistant** skill instead.)
2. **Answer Assistant's questions.** Assistant asks how you handle email today, one question at a time. Then it shows a plan for the project. Check that sending a reply needs your approval, ask for any changes, and approve the plan.
3. **Connect Gmail.** If Gmail isn't connected yet, an admin opens the project's **Connections** page, selects **Add connection → Gmail**, and signs in. This adds Gmail to the project. Then tell Assistant it's done.
4. **Start a run.** Open the agent Assistant created and select **Create manual run**. Enter a **Run name**, such as `First inbox review`, and select **Create run**.

   This is a real run, so the agent reads your actual inbox.
5. **Approve the drafts.** When a reply is ready, it appears in the project's **Inbox**. Read the draft, then select **Approve** or **Reject**. To change the draft first, select **More → Edit & approve**.
6. **Check the result.** When the run is **Done**, open it and read **Output** to see what the agent did with each email.

## Fix what's wrong

If the result isn't right, tell Assistant:

```text
Review the first inbox review. Newsletters shouldn't be in the reply list.
```

Assistant finds the cause and suggests a fix, which it applies once you approve it.

## Next steps

- [Run it every morning](../runs/schedules.md).
- [Get requests in Slack](../workspace/notifications.md#send-requests-and-notes-to-slack).
- [Add a teammate](../workspace/team.md).
