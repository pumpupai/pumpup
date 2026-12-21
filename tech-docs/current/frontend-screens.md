# Frontend — screens

The operations surface over projects, their agents and the runs: per project its chat (**Assistant**), an **Inbox** for answering the agent's requests, **Agents**, **Triggers**, **Tables**, **Connections** and **Settings**, per agent an **Overview**, **Progress** (Board and List), **Instructions** and **Settings**, a page per run, **New project**, and the workspace **Logs**. Code: `frontend/src/ui/screens/{apps,agents,audit,forms,inbox,newapp,playbook,tables,triggers,workspace}/`. Conventions: `frontend-arch.md`; RPC surface: `rpc-fe-be.md`.

The SPA is for viewing and for end-user work. Projects and agents are built and changed in the assistant (`assistant.md`). Outside the chat the SPA edits only the name and the context files of a project and of an agent, deletes, and starts runs.

Wording:

- **The user sees "agent" for the definition a team authors**, and code, routes, RPC names and the `/agents/` URL segment use the same word, as does this page.
- The user-facing word is "run". Much of the code and the Inbox's `?session=` parameter still say *session*.

## Routes and navigation

- `/` has no page: it redirects to `/projects/new`. `/projects/new`, `/logs` and `/settings/*` are workspace pages.
- Inside a project: `/projects/:projectId` (the assistant), `/inbox`, `/agents`, `/results`, `/tables`, `/forms`, `/forms/:formId` (a form's fill page), `/triggers`, `/connections`, `/settings`. An agent is `/projects/:projectId/agents/:agentId/:tab?` (Overview, Progress, Instructions, Settings). A run has its own page, `/projects/:projectId/agents/:agentId/runs/:runId`.
- Breadcrumbs only where a page has a parent: a form's fill page (Forms › form) and a run page (project › run). The project's top-level pages (chat, Inbox, Agents, Results, Tables, Forms, Triggers, Settings, Connections) have none: the pane names the project and lights the page, and each page has its own heading (the chat and the Inbox have none: the Inbox opens on its tabs).
- All hrefs come from `routes.ts`. `RunScreenViewModel` rewrites a run link whose project or agent ids do not match the run.
- A project's icon is a Lucide name (`ProjectIcon`); a name Lucide lacks shows the default glyph. A new project starts at `layout-grid` and the assistant sets the real one. The SPA has no picker.

## Project pane and phone bars

The frame (rail, pane, phone bars) is in `frontend-arch.md`, Shell. What the pane and bars hold:

- **Pane** (`ProjectPane`, `useProjectPaneViewModel`) answers "is it working?" (the Inbox link answers "what do I need to do?"): the project's name, with a gear menu at the right (Settings and Connections), over a pulse line (when it last ran and when a schedule fires next; "No runs yet" before the first), links to Assistant, Inbox (the project's waiting runs, counted from the pane's own runs of the project, plus unread notes), Agents, Results, Tables (its total is the project's tables), Forms (lit on a form's fill page too) and Triggers.
- **Suggested fixes** (only when runs failed today and are still unanswered: today's runs in `ERROR` started after their agent's latest `DONE` run, so a run that succeeds after a fix clears them; by start time, as `RunRow` has no finish time): one row, "N runs failed today". For the owner it is a button with "Fix with Assistant" under it, opening the chat with "Some runs failed today. Find out why and fix my project." in its box (the Assistant finds the runs itself). A member, who has no chat, sees it as plain dimmed text.
- **Working on** (the running runs, newest first, five shown, each in small text with a blinking green dot, opening the run; "Nothing running" when none).
- A phone has a top bar everywhere (the project switcher and the workspace menu) and, inside a project, a bottom bar from the pane's view model: its first five links (Assistant to Tables), then More (Forms, Triggers, Settings, Connections), which slides the other pages up from above the bar. The bar steps aside while the chat's message box has focus (`chatComposerFocused`); a phone lets go of the box after sending, so focus means the keyboard is up. The shell's bars swap without animating.

## Run display (`sessionDisplay.ts`)

The backend derives `status`, `currentStepId` and `waitingSince` onto each run row; the FE does not compute them. A step's colour and glyph come from its `group` (`groupColor`, `StepGroupIcon`), so two steps in one group look the same. `actorLabel` is the one place that names agent / human / platform ("System").

## Inbox (`InboxScreen` + `InboxViewModel`)

One project's runs waiting on a person (`runs.list` with status `WAITING`), each row its name and how long it has waited, with no agent shown. The request header names neither the agent nor its face. The selected run is always `?session=<runId>`; with none, the first row is written there. The Inbox is one rounded card filling the space between the rail and the pane, flush with them at its sides and a small step in from the top and bottom; on its route the shell drops the page colour and the rail's and pane's borders (`AppShellViewModel.onGround`), so the card floats on the side bars' own ground. The list column opens with the Requests / Notifications switch (with their counts) and the push bell at the right, inset as the rows are (`notifications.md`). A computer shows the Reader: the queue beside the selected run's request (`RequestPanel`, reusing `SessionView`'s request section). Both tabs share one list-beside-detail layout and detail header (`MasterDetail`, `DetailPanel`). A phone shows Focus: one request at a time, with previous and next. There is no view choice.

A second tab, **Notifications** (`/inbox/notifications`), lists the agent's sent notes for the project (`notifications.md`).

Answering a request here selects the next one (the last stays open), and the answered row drops out of the list on refetch. A run that leaves the queue another way stays open while selected, showing who answered it.

## Tables (`TablesScreen`)

- View only. A picker of the project's tables (`?table=`, else the first) and its description, then the rows as a server-paged `mantine-datatable` grid (`?page=`, 50 a page, newest first) from `projects.tableRows`. Columns are the table's `fields`, key field first and pinned. Cells use `metadataDisplay`: lists comma-joined, nested values as JSON code, an absent field empty. Row writes send no nudge, so the rows refetch on window focus and page change. With no tables, a pointer to the Assistant.

## Results (`ResultsScreen`, `/projects/:projectId/results`)

The files the project's agents published (`projects.results`), a card per publish, newest first: agent, run link and time over the files as the request cards (`Attachments`). Filters in the URL: agent (`?agent=`) and a date range (`?from=`, `?to=`, the end day included); paged by publish (`?page=`, 20). The run nudge refetches it. View only: no removal.

## Forms (`FormsScreen`, `/projects/:projectId/forms`)

A card per form (`TriggerCard`): its name opening its fill page, "Starts <agent>", a "Public" badge while it has a public link, and its description. "Edit with Assistant" (owner) opens the chat, as there is no form editor.

## Form fill page (`FormFillScreen`)

A form's fill page, crumbed under Forms, with **Share** at its top right: a popover with the owner's "Public link" switch (`projects.setFormPublic`; off asks first, as it kills the link) and, while on, the link to copy or open; a member sees the link or that there is none. It has a control per field (`FieldInput`, shared with the Inbox through `fieldForm.ts`), an "Anything else?" box, Submit and a "Submit another" switch, kept per form in this browser. Submit calls `runs.submitForm` and shows a toast; with the switch off it opens the run, with it on it clears the form and the toast links the run.

## The agent page (`AgentDetailScreen`)

- Reached from an agent card's "Full instructions and runs" on the Agents page, which is the agents list.
- **Overview** — a count per run status (each opens Progress), then the newest runs.
- **Progress** — Board or List by `?view=`, both grouping the agent's runs by current step, one column or group per declared step in graph order (`AgentSessionsViewModel`). A card or row opens the run page.
- **Instructions** — the agent's instructions and steps. **Settings** — below.
- A run that another agent started is an ordinary run of its own agent on all of these, and nothing marks it.
- **Into the chat** — the owner gets "Improve in Chat" on the agent page, "Discuss with Assistant" on the run page, and "Discuss with Assistant" on an Inbox request or note. Each opens the assistant with a draft in its box ("Help me improve [agent](link): ", "I have a question about [run](link): "; a note's title stands for its run), not sent (`useOpenChatWith`, `chatDraft`). Members see none.

## Project Settings, Connections

- **Settings** — the "Edit in chat" card, then titled sections of rows under hairlines, each row a label, its value and an action at the right (`SettingsSection`, `SettingsRow`, after Tailwind UI's settings screens): General, Shared agent context, and a Danger zone titled in red. In them: the name (`projects.update`), **Team** (the members: an owner adds and removes them, and a per-row toggle makes one an owner, off for the last owner; `ProjectMembers`), then the context every agent of the project shares: **Instructions** (read-only), **Data** (files editable by the owner, metadata read-only, and the scratch pad read-only) and **MCP connections** (read-only; `mcp-client.md`). Then delete (`projects.delete`), which removes the project's agents, runs and history. Only the owner renames and deletes. The Data section is one view and view model for both owners (`ui/screens/context/`).
- **Connections** — the project's bound MCP connections, each with a status badge and a remove button, and **Add connection** (the picker, `mcp-client.md`), then **Slack** (the owner picks the channels requests post to; `notifications.md`).

## SessionView — the run detail (`SessionViewModel`)

The body of the run page and of the Inbox's reader. Data: `runs.get`, `hitl.requestDetail` (the open request, at most one), `events.list` for the run, and `agents.get` for step labels.

- **Header** — the trail (project › run; the agent pages stay out of it), name, status, the actions menu, and a provenance line: the current step and how and when the run started. A run started by another agent says "Started by <parent>", a link to the parent's run page (`runs.get` on `origin.parents[0]`); a deleted parent falls back to "by an agent".
- **Open request** — on the run page, a callout that links to the request in the project's Inbox. In the Inbox, the request is answerable in place: the summary, the agent's recommendation, attachments, then approve / reject, or the elicitation form with Decline beside Submit (an optional note, then **Confirm decline**). After an answer it stays, muted, and says who answered.
- **Started runs** (`StartedRuns`) — on a run that called other agents: a count line by status, or "N of M finished" while the run waits for them, then the runs attention first (waiting, failed, running, stopped, done; newest first within each), each opening its run page. Ten show; "Show all N" expands in place. Data: `runs.list` with `parentRunId`, direct children only.
- **Progress** — one card per step the run has visited, derived from the events, oldest first: `RunCreated` opens the first visit and each event with a transition closes one. Each card shows the checklist snapshot and that visit's log. The latest visit opens on its own and follows the run as it moves on, until the reader opens or folds one; the rest start folded. Steps not yet visited are not shown.
- **Rail** — one section per area that has content, in the order Output, Input, Working: text (markdown), data rows, files. Output files are preview cards; input and working files are plain links. On a narrow pane the same areas show in the work column instead: they render twice and a container query picks one.
- **Elicitation form** (`useRequestViewModel`, `FieldInput`) — one Mantine control per `Field` arm, with values kept in the wire shape. A `FileField` uploads on pick (`POST /rest/uploads`) and its form value is the answer itself.

Answers write `hitl.decide` / `hitl.provide` / `hitl.decline`, then invalidate. Other actors' changes arrive through the nudge stream (`frontend-arch.md`).

## Agent Settings (`AgentSettings`)

One scrolling page. It opens with an "Edit in chat" card that links to the assistant, because everything except Name, Files and the webhook is read-only. The instructions and steps are the Instructions tab.

- **Name** — editable (`agents.update`).
- **Data** — context files (upload, download, detach; `upload.md`) and the read-only metadata table. The upload accept-list in `hooks/uploads.ts` mirrors the backend allowlist by hand.
- **Triggers** — the schedule, read-only, with the cron in English (`cronstrue`), and the schedule's input text and data, and the webhook card (`AgentTriggersViewModel`, also on the Triggers page): a Docs link and an on/off switch (off asks to confirm), the URL in a read-only field with copy, and the mode (`SegmentedControl`) with its fields in a `@mantine/form`, saved with one button. Members see it read-only (`triggers.md`).

## Agent and run actions

View-model hooks own the mutations, the invalidation and the confirm modals (`AgentActionsViewModel`, `SessionActionsViewModel`). Owner items are gated by `useIsProjectOwner()`: one of the project's owners, read from the cached `projects.list`.

- Agent: delete (owner); its name and context files are read-only for other members. Project: delete (owner), in project Settings.
- **Create manual run** — a modal with an optional name, input text, input data JSON and input files (uploaded first through `POST /rest/uploads`); then `runs.create`.
- Run: **Stop** (`runs.cancel`, optional reason), **Resume** on a stopped or errored run (`runs.resume`; the reason becomes a note the agent reads on its next turn), **Delete** (owner).

## Agents (`PlaybookScreen`, `/projects/:projectId/agents`)

What the project does, in a centred column. The page title "Agents" with "Edit with Assistant" (owner only; it opens the chat with a request started in its box, `useOpenChatWith`), over a fixed line on what the page shows. Then a project card: its icon, name and what it does (`ProjectDetail.summary`). Then **Agents**: a card per agent (one `agents.get` each) with its face, its name, "Triggered by" and how its runs start as small badges (its schedule, "· Paused" when off; "Webhook" with a webhook token; each form that starts it, linking to its fill page; none when it has none) a paragraph on what it does (`AgentDetail.summary`), and a footer row, "Full instructions and runs", linking to the agent's own page (its trail is project › Agents › agent). No steps, instructions or drill-down. The summaries are written after each chat turn (`assistant.md`, Playbook summaries).

## Triggers (`TriggersScreen`, `/projects/:projectId/triggers`)

How the project's runs start, schedules and webhooks, a section per kind (a title, one line on what it does, its action at the right, then a card per item or "No … yet."). Every card has the same layout (`TriggerCard`: an icon, then one column with the name, "Starts <agent>" and the body, and a control at the top right), and every URL is the same read-only field with copy (`CopyField`). **Schedules**: each agent's schedule in words ("· Paused" when off), read-only; "Edit with Assistant" opens the chat with a request started in its box (owner only, `useOpenChatWith`), as there is no schedule editor. **Webhooks**: each agent's webhook that is on, as the agent settings' own webhook card (`AgentWebhook`: a Docs icon, the "On" switch, the URL, how a call authenticates), one `agents.get` per agent for its token. The owner's "Add webhook" menu lists the agents without one; picking one turns it on (`agents.setWebhookEnabled`) and its card appears.

## New project (`NewProjectScreen`, `/projects/new`)

The onboarding: a workspace with no projects lands here (`/` redirects), and "Build new project" opens it from everywhere.

- Laid out as a blank assistant: the question ("What shall we automate, <first name>?") and the chat's message box below, its placeholder saying it takes a job or any question, with three starters over it in the same tray as the assistant's (`ChatDock`, `useStarters`: "What can I do with Pump Up?", "Ask me about my manual work", "Suggest a project for my business"), each sending its question as the first message. They hide on typing, on the x, while the project is made, and from the start when the marketing site sent an idea; the tray's buttons are off while it slides away. No project exists until the first message: sending creates a project named "New project", sends the text as the chat's first message and opens the chat.
- Under the question, "Start from a skill": a card per enabled Pump Up skill (`skills.list`, author "Pump Up"), with its team's icon. A click creates the project as above and sends "Build a project with the <name> skill." (`skills.md`).
- When the server refuses the name "New project" as taken (409, names are unique across the org) it retries once with the time appended (`createWithFreeName`).

## Logs (`LogViewerScreen`, `/logs`)

A tenant-wide audit table over `events.list`, at `/logs` (workspace menu, "Logs"). Code: `ui/screens/audit/` (`useLogViewerViewModel`, `LogViewerScreen`, on `mantine-datatable`).

- **Columns are `EventRow` fields as they are**: type, time, agent name (the column is titled "Agent"), source, owner, transition target, run id. The payload is not shown; a row click opens the run (`?session=`).
- **Sort** is fixed, newest first, done by the server. Pages of 50.
- **The URL holds all filter state** (`useQueryFilters`): `agentId`, `runId`, `from` / `to` (dates; `to` is inclusive), `page`.
- A filter value that does not parse matches nothing: the table is empty and no fetch is made. It never means "ignore the filter and show everything".
- The backend's `types` and `source` filters have no UI yet. They wait on enum values in the codegen ([#51](https://github.com/pumpupai/monorepo/issues/51)).
- Deep links: `routes.logs({agentId?, runId?})`, used by the shared `ViewEventsButton`.

## Gaps

- `ESCALATE` decisions are not shown in the UI; approve / reject hotkeys are still to do (#52).
- More: `known-issues.md` (Run detail and Onboarding rows).
