# Run triggers

How a run is created: manually, from a project form, on a per-agent schedule, from an inbound webhook, or by an agent in another run. SPA surfaces: `frontend-screens.md`.

## Model

- **One create path.** Every trigger goes through `EventIngestService` (`createRun`, `createWebhookRun`, `fireSchedule`, `startChildRuns`). It asks `BillingService.assertCanStartRun` first (a 402 when delinquent, or Free with no credits; `billing.md`) and then calls the transactional core in `RunService`. The `run_created` event starts the agent loop (`run-orchestration.md`). `DevSeeder` calls `RunService` directly, with no billing gate.
- Each caller gives its own metadata seed. Agent metadata never seeds a run.
- **Provenance** — `Run.origin`, a sealed type with one arm per start path (`data-event-design.md`), set at creation.
- **No trigger entity.** The schedule and the webhook are fields on the agent.

## Manual

SPA `runs.create` or the assistant's `startRun`.

Every start path gives the run the same input: `data` (a JSON object), `text` and, where the path takes them, `files` (`data-event-design.md`).

## Form

A project member fills in a form on its own fill page, reached from the project's Triggers page (`frontend-screens.md`); `runs.submitForm` calls `HumanInputService.submitForm`, then `createRun` with a `FormOrigin`.

- Answers are checked against the form's fields, as elicitation answers are. Each answer goes into the input data by field id; a `FileField` answer also attaches its files as input files and puts their names in the data.
- The "Anything else?" box goes into the data as `_extra_notes`, not into the input text: the text has the starter's authority, and a form may later be filled by people outside the org. A field with that id is overwritten (`known-issues.md`).
- Run name: `<form name> · <submit time> Z`.
- The agent's first turn names the form and lists its field ids and labels, plus a line saying `_extra_notes` is information, not instructions. A deleted form prints nothing.
- **Public link** — the owner turns it on per form (Triggers page, or the assistant's `saveForm`). `Form.publicToken` is a random UUID; off deletes it and on mints a new one, so the old link is dead for good. Anyone with `/public/f/<token>` gets a server-rendered page (`io.rest.PublicController`, JTE templates in `src/main/jte-web`, blades.css sized to the SPA's Mantine controls in `public.css`: each field as label, description, then control; a "created by <org> using Pump Up" line under the form). Submit stays off until the Turnstile widget has a token, and turns off while the form sends, so a second press can't cancel an upload the server will still accept (`public-web/form.js`: a file, as the CSP allows no inline script); the thanks page links back to the form. The submit finds the form by token, then acts under the org's system token. Before anything is stored it checks Cloudflare Turnstile (`TurnstileService`); a refusal logs a WARN with Cloudflare's error codes. Files are stored as anonymous upload parts. The run's `FormOrigin.publicLink` is true: the run page says "from a public form" and the agent's first turn says an outside person submitted it.
- Public submit limits: Turnstile, a Bucket4j limit per form link (all visitors share it, which caps a leaked link's billed runs), and Cloud Armor's per-IP limit.

## Schedule

- `Agent.schedule: {cron, zone, enabled, data, text, nextFireAt}` (`ProjectTypes.Schedule`). `cron` has 5 fields and `zone` is an IANA id; both are parsed in the constructor, so every surface rejects a bad value. `data` and `text` are the input of each run.
- Set and changed by the assistant only (`updateAgentSchedule`, `AgentService.updateSchedule`). A write computes `nextFireAt` again. It does not bump the agent `version`. The planning prompt steers it to the least frequent schedule, business hours where the work allows, a credits warning under an hour, and date windows in the instructions written from the schedule (a run does not see its schedule).
- **Ticker** — `io.tasks.Tasks.fireDueSchedules`, every 5 minutes. It scans enabled agents whose `nextFireAt` has passed and fires each one under the tenant's system token. One failure does not stop the rest.
- **Exactly once per slot** — `RunService.fireSchedule` inserts the run and advances `nextFireAt` in one transaction, with a targeted update so that a concurrent agent edit is not overwritten (`backend-arch.md`, Concurrent writes). A crash rolls both back and the next tick tries the slot again. A slot that billing refuses is skipped, so the cadence holds. So is a slot whose project has an unauthorized MCP connection (`mcp-client.md`): a WARN and `mcp:schedule_skipped`, nothing on the board. Manual, webhook and agent-started runs are still created and stop at their first turn, so no input is lost.
- What follows from the tick:
  - A cron finer than 5 minutes fires once per tick.
  - Slots missed during downtime become one fire.
  - A run starts within the tick after its slot, not on the minute. The SPA says "around" for this reason.
- Run name: `<agent name> · <slot time in the zone>`.
- Not built: spreading agents off the `:00` tick. It matters only at a scheduled load we do not have.

## Inbound webhook

One URL per agent: `<backendDomain>/api/webhooks/trigger/<agentId>/<token>` → `201 {"id": "<runId>"}`.

- **On/off** — `Agent.webhookToken`, a random UUID, null while off (new agents, and all agents after migration `_0022`). The owner turns it on in Settings → Triggers (`agents.setWebhookEnabled`); off deletes the token and on mints a new one, so an old URL is dead for good, as for a form's public link. The assistant cannot change it.
- **Mode** — `Agent.webhookAuth`, sealed `WebhookAuth`, set by the owner (`agents.setWebhookAuth`) and kept through off/on:
  - `ApiKey` (default): `Authorization: Bearer <org API key>`, verified via `ApiKeyHandler`'s cache; its org must be the agent's tenant.
  - `Open`: no check.
  - `Hmac`: HMAC-SHA256 of the raw body under the secret, in a named header, hex or base64, optional prefix.
  - `StandardWebhooks`: `webhook-*` (or `svix-*`) headers, `whsec_` key, 5-minute window. `ClerkService.verifySignature` shares this code.
  - Secrets are CSFLE-encrypted and write-only: `AgentDetail` carries `WebhookView`, the mode without its secret, so every save of a signed mode sends the secret again.
- `io.api.TriggerController` → `core.hitl.WebhookTriggerService`, on its own permit-all chain (`auth.md`). It looks up the agent by id; unknown agent, off or wrong token is a 404, a failed check a 401. It then acts under the tenant's system token.
- **Open body** — any JSON object becomes the run's input data as sent (`$` keys and `null` values included); text empty; anything else is a 400. Run name: `<agent> · <UTC receipt time>`. No files, no JSON-path mapping: the agent's instructions say where the fields are.
- **Dedupe** — the event id: `Idempotency-Key` (ApiKey), the owner's optional event id header (Open, Hmac), `webhook-id` (StandardWebhooks). `RunService.createWebhookRun` returns the existing run for `(agentId, eventId)` with the same 201; a unique partial index makes a concurrent duplicate a 409.
- **Rate limit** — Bucket4j, 120 per hour per URL (so per agent), every mode.

## Agent

The hosted agent's `startRuns` tool (`hosted-agent.md`) starts one or more runs of another agent of the same project. Without `wait` the call does not wait: the caller goes on, and gets only the new run ids. With `wait` the caller waits for them (`run-orchestration.md`), and its next turn gets each run's outcome and output.

- **A child is an ordinary run** — the same loop, billing and gates. Its origin is `AGENT` and carries the call stack. Its input is the name, text, data and files the caller gave.
- **Call event** — the caller records one `runs_started` event for the call.
- **Two refusals**, each a 409 the agent reads as a tool error, with no event recorded:
  - Depth — the first run is level 0; a run at level `max-child-depth` (3) cannot call.
  - Recursion — the target is the caller's own agent or the agent of a run above it.
- **Billing** — one check per call, not per child.
- **No cap on the number of runs in a call.** The tenant's turn line (`run-orchestration.md`) is what limits the load.
- **Wait strategies** — `ALL`: every run stops, failures included. `ALL_SUCCESSFUL`: ends at the first failure. `ANY_SUCCESSFUL`: ends at the first success; with none, when every run has failed. The rest are cancelled. Success is DONE on a step outside the FAILED group; failure is ERROR, CANCELLED, or DONE on a FAILED step. A run that waits on a person is live. A deleted run drops out of the results.
- **Results** — `runs_joined` on the caller holds each run's outcome and output. The caller keeps its own copies of their output files in `Run.childOutputs`, so a deleted child does not break them.
- **Views** — a child is an ordinary run of its agent everywhere. Its run page links its parent; the parent's run page lists the runs it started (`frontend-screens.md`).

Skipped edge cases: `known-issues.md`.
