# Notifications — Knock

End-user notifications (in-app feed, email, Slack and web push) through [Knock](https://knock.app). **Pump Up decides who** gets a notification (an explicit recipient list per trigger). **Knock decides how** (channels, templates, preferences, opt-outs).

## Workflows

Workflow keys are code constants (`KnockService.WF_*`); the templates are in the Knock dashboard.

| Workflow | Channels | Trigger |
|---|---|---|
| `work-requests` | email + Slack + push | An approval or elicitation request |
| `agent-exceptions` | email + push | An `exception` event; a run that stops as CANCELLED or ERROR, or closes on a failure step |
| `agent-notes` | in-app + email + Slack + push | A note the agent sent with `notifyMembers` (`addNote`); a timeline-only note is silent |
| `org-events` | email, **admins only**, no opt-out | `kind`: a user joined, a project was created or deleted, credits low or out (`billing.md`), an MCP connection switched to `REAUTH_REQUIRED` (once per switch) |

- One row per event, with the decision behind each: `reference/notifications.md`. `run-events`, `agent-activity`, `billing` and `mcp-connections` are disabled in Knock, not deleted.
- **In-app lists only agent notes.** Requests and exceptions have no in-app step: their toasts come from the nudge stream (Frontend, below), and requests live in the Inbox. Everything else is email, Slack and push.
- **Email and push are batched per project.** The three agent workflows run their in-app and Slack steps per event, then a 5-minute batch step keyed on `data.projectId` that sends the first event at once. When the window closes, one email and one push cover the rest, and with more than one they link to the project's Inbox (the Notifications tab for notes). The push link is set by the push template's payload override.
- Every other event is silent. The switch in `NoticeService.mkNotice` is the one place that decides; `KnockService.mkTrigger` maps each notice kind to its workflow.
- **Run notifications go to the project's members only** (`auth.md`), the acting user included. An org admin who is not a member gets none.
- **A system stop for an unauthorized MCP connection (`Run.autoResume`) sends no `agent-exceptions` notice**: the admins get `org-events`, and the reconnect resumes the run.
- **Free text rides as `title` + `body`.** `title` is the first line, heading marks dropped, cut to 80 chars (`NoticeService.mkTitle`): the feed list, toasts and the email subject use it. `body` is the full Markdown, for the email, Slack and the open note. The event-type wording ("Approval needed", "Exception on …") is in the templates.
- `data.path` is a deep link into the SPA: the Inbox with the run open (`/projects/<projectId>/inbox?session=<runId>`) for a request, else the run page (`/projects/<projectId>/agents/<agentId>/runs/<runId>`).

## Backend

- `pumpup.core.hitl.NoticeService` — after commit, loads the run of each recorded event and raises an `AppEvents.NoticeRaised` for one that notifies.
- `pumpup.external.KnockService` — async listeners on `AppEvents`. `onNoticeRaised` sends the notice to the project's active members. Tests mock the bean.
- Each tenant is also a Knock tenant (id = the org id), for branding and preference defaults.
- **Users are registered with Knock** on sign-up (`identifyUser`; `_0013__KnockUsers` backfilled the existing ones), so the preference center link resolves. Triggers still identify recipients inline.
- `org-events` recipients are the org's admins, fetched via `OrgDirectory.findAdminExternalIds` (`ControlPlaneOrgDirectory` calls `GET /internal/tenant/admins` on the Control Plane).
- Every trigger sends an `Idempotency-Key` derived from the event id.
- `system.notificationToken` (RPC) returns a user token signed with the dashboard signing key (Knock's enhanced security mode), valid for 1 day. The two Slack tokens below are the same token plus resource grants.
- Config: `app.third-party.knock` (`KnockProps`). The Development keys come from the gitignored `local.env`; prod keys come from Secret Manager.

## Frontend

`ui/common/knock/AppKnockFeed.tsx` wraps the shell: Knock's feed provider with the server-made token, filtered to `agent-notes`, unarchived, and inside a project to that project's notes (trigger-data filter on `projectId`).

- **Notifications tab** — the Inbox's second tab (`/projects/<id>/inbox/notifications`, `NotificationsTab`): the notes beside the open one (`?note=`), its Markdown body and a link to the run. Opening marks it read; Dismiss archives.
- **Badge** — the Inbox nav count is waiting runs plus unread notes; the tab shows the unread count.
- **Toasts** — a Mantine toast for each note, request and exception that arrives in real time, its title prefixed by kind ("Note:", "Input:", "Exception:"); a click opens its run or request. Notes toast from the Knock feed (`FeedSync`): the socket event carries the whole first page, so only items inserted after the subscription started are shown. Requests and exceptions toast from a `Toast` nudge (`NudgeService.onNoticeRaised`, `ui/common/LiveToasts.tsx`); the nudge goes to every tab of the org, and the tab shows it only inside its app, or outside any app for an app the user is a member of. All toasts show top right (top centre on a phone). State refresh is the nudge stream (`frontend-arch.md`).
- Config: `knockPublicKey` per environment and `knockFeedChannelId` in `config.ts`.

## Web push — FCM

- **Path:** Knock's FCM push channel sends to Firebase Cloud Messaging; Firebase is on in each env's GCP project for FCM only. Knock has no web-push channel of its own.
- **Billing:** Knock makes one push message per device token, so a user with two devices counts twice.
- **The browser owns its token.** `infra/push.ts` gets the FCM registration token (`getToken`, deprecated: `known-issues.md`) and writes it into the user's Knock channel data with the user token. The data holds one token per browser; Knock has no per-token edit, so each write reads, merges and overwrites. No backend code.
- **Turn on:** Settings → Preferences "Push on this device" (Enable/Disable), and a bell button beside the Inbox's tabs, on both tabs (crossed out while off, green while on; its tooltip says what a click does), hidden where the browser blocks or lacks push. Inside the installed app, a banner across the top of every page ("Get notified when agents need you" and Enable, `PushBanner`) stays, with no close, until push is on for that device: push is the main reason to install. On iOS outside the installed app both open the install dialog (`known-issues.md`).
- **State:** the `pushState` Observable (on, off, denied), shared by both. The stored token in `localStorage` marks push as on in this browser: `doSyncPush` (once per Knock client, in `AppKnockFeed`) swaps it for the current token, since FCM can rotate it. Disable removes the token from Knock and the stored copy; the browser permission stays.
- **Worker:** `public/sw.js` handles the push itself, without Firebase's worker code (`getToken` needs none). It shows the push unless a Pump Up window has focus; a focused window gets nothing extra (the tab toasts it). Firebase's own rule, no visible window, missed an open PWA covered by another app, which Chrome still reports as visible.
- **Click:** the worker focuses an open Pump Up window and posts it `data.path`, which `doListenPushClicks` (`main.tsx`) routes to; with none open it opens a window at the path.
- Config: per env `firebase` and `firebaseVapidKey`, plus `knockFcmChannelId`, in `config.ts`.

## Slack — SlackKit

- **Each project posts its requests and sent notes to Slack channels it picks.** Only `work-requests` and `agent-notes` have a Slack step.
- **Knock holds the Slack data, not us.** The workspace bot token is channel data on the Knock tenant, written by Knock's OAuth callback. A project's channel picks are channel data on a Knock object `apps/<projectId>`, written by the browser through SlackKit. Nothing in our backend reads either, so neither is mirrored.
- **Trigger:** a request's or sent note's `NotificationTrigger` carries its project id, and `runTrigger` adds the `apps/<projectId>` object as one more recipient. Knock posts to its channels with the tenant's bot token and skips the Slack step for users.
- **Who:** an org admin connects the workspace (Settings → Slack, `system.slackToken`: a read grant on the tenant). The project owner picks the project's channels (project Settings → Slack, `projects.slackToken`: that grant plus read and write on the project's object).
- **Clicks:** Slack posts every button click, link buttons included, to the Slack app's Interactivity Request URL, `<server domain>/webhooks/slack` (set by hand in the Slack app settings). `WebhooksController.ackSlackClick` returns an empty 2xx and reads nothing, so Slack shows no warning on the button.
- Frontend: `ui/common/knock/KnockSlackScope.tsx` (`OrgSlackScope`, `ProjectSlackScope`) wraps SlackKit's providers; the screens use SlackKit's headless hooks with Mantine. `slackClientId` (public) and `knockSlackChannelId` live in `config.ts`.

## Preferences — Knock's hosted center

Settings → Preferences opens Knock's hosted preference center in a new tab. `system.notificationPreferencesUrl` asks Knock for the user's signed link (`KnockService.mkPreferencesUrl`, a plain `RestClient` call: knock-java 1.0.0 lacks the endpoint). The link does not expire. The center edits the user's default preferences, not per-tenant ones; the agent rows (notes, requests, exceptions) offer email and push. Requests and exceptions offer no in-app option: their toasts are always on. `org-events` has no row: it overrides preferences.

## Dashboard state (click-ops)

- Knock environments: Development (local), Staging, Production. Templates are promoted with commits; the preference center with the dashboard's "Copy to…".
- Owned by the dashboard: one workflow per `WF_*` key, made by hand in each environment; the environment default preferences; the hosted preference center and its rows; the email provider; branding.
- In-app feed channel: key `in-app`, id `d94d716c-ca46-4672-a076-c2bfeae3e7c3`.
- FCM push channel: key `fcm`, id `7c847c1d-0fa0-495b-9d51-d80394b29e25`; per env the GCP project id and the `knock-fcm` service-account key (made by hand), token deregistration on. No channel payload override: `sw.js` sets the icon and routes the click. The push steps (`push_1`) use `data.title`, and their template override sets `data.path` for a batch.
- Slack channel (SlackKit), one Slack app per environment; its client id and secret live in the Knock channel. Development has the "Pump Up (dev)" app; the prod app is not made yet.
