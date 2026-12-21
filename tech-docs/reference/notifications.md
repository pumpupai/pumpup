# Notification workflows

One row per Knock workflow. Code: `NoticeService.mkNotice` and `KnockService` (`mkTrigger` and the `on*` listeners). Mechanics: `current/notifications.md`. Channels are the same in Development, Staging and Production.

## Workflows

| Workflow | Event (code) | When it happens | Recipients | Link (`data.path`) | Channels today | Decision |
|---|---|---|---|---|---|---|
| `work-requests` | `ApprovalRequested`, `ElicitationRequested` | The agent asks for an approval or for information | App members minus the actor; the app's Slack channels | the request | toast (nudge stream), email, Slack, push | toast (nudge stream), email, Slack, push, app members including the actor |
| `agent-exceptions` | `ExceptionRaised` | The agent reports an exception | App members minus the actor | the run | toast (nudge stream), email, push | toast (nudge stream), email, push, app members including the actor |
| `agent-exceptions` | `RunStopped`, status not DONE | A run is cancelled, or stops as ERROR (retries used up). Not a stop for a broken MCP connection | App members minus the actor | the run | toast (nudge stream), email, push | toast (nudge stream), email, push, app members including the actor |
| `agent-exceptions` | `RunStopped`, DONE on a failure step | A run closes on a step in the FAILED group | App members minus the actor | the run | toast (nudge stream), email, push | toast (nudge stream), email, push, app members including the actor |
| `run-events` | `RunCreated` | A run starts: manual, schedule or webhook. Not a run that an agent starts | App members minus the actor | the run | in-app, email | removed from code; workflow disabled in Knock |
| `run-events` | `RunStopped`, DONE, not a failure step | A run finishes cleanly. Not a run that an agent started | App members minus the actor | the run | in-app, email | removed from code; workflow disabled in Knock |
| `agent-activity` | `Action` by the AGENT | Every `recordAction` call, and the agent's file attach and publish | App members minus the actor | the run | in-app (off by default) | removed from code; workflow disabled in Knock |
| `org-events` | `UserCreated` | A user signs in for the first time | All org users minus the new user | none | in-app, email | org admins minus the new user, email |
| `org-events` | `AgentCreated` | An agent is created (app chat) | App members minus the creator | the agent | in-app, email | removed (the event stays for `NudgeService`) |
| `org-events` | `AppCreated` (new) | An app is created | – | the app | – | org admins, email |
| `org-events` | `AppDeleted` | An app is deleted | – | none | – | org admins, email |
| `org-events` (was `mcp-connections`) | `McpConnectionReauthRequired` | A connection needs a new sign-in or more access, once per switch | Org admins | `/settings/mcp` | in-app, email | org admins, email |
| `org-events` (was `billing`) | `CreditsLow` | Metronome alert: credits low or out | Org admins | `/settings/billing` | email | org admins, email |
| `agent-notes` (new, #224) | `Note` with `notifyMembers` | The agent sends a note: a report, a side effect, an alert | App members; the app's Slack channels | the run | in-app, email, Slack, push | in-app, email, Slack, push |

`run-events`, `agent-activity`, `mcp-connections` and `billing` are disabled in Knock, not deleted. No workflow leaves out the acting user, except "user joined", which leaves out the new user. `org-events` has "Override recipient preferences" on: admins cannot opt out.

## Silent events

No notification: `ApprovalDecided`, `ElicitationProvided`, `Action` by a user or the platform (including a run moved by a workflow edit), `Note` (timeline only), `RunsStarted`, `RunsJoined`, `Timeout`, `Assignment`, `RunStopped` for a broken MCP connection, and `RunCreated` / clean `RunStopped` of a run that an agent started.
