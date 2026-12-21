# Data and event model

Four objects (project, agent, run, event) and the rules for writing them. The model is general: an approval is one event type among several, not the shape of the product. Code: `project` (`Project`, `Agent`, `ProjectTypes`), `pumpup.domain.run` (`Run`, `Event`, `RunTypes`), `pumpup.domain.data` (`Form`); writes in `pumpup.core.hitl` (`EventIngestService`) and the domain services (`ProjectService`, `AgentService`, `RunService`, `FormService`).

## The four objects

- **Project** — one job: a `name` (unique per tenant, case-insensitive) and an `icon` (a Lucide name in kebab-case, shape-checked only; `layout-grid` until the chat sets one), `owners` and `members` (user ids; `auth.md`). It holds the agents that do the job and the context they share: markdown `instructions`, an operator-set `metadata` bag, context `files` (`upload.md`), the bound MCP connections (`mcp-client.md`) and a `version` int. It also holds a `scratchPad`: one JSON object, at most 4 KB, that its agents write as they run (`hosted-agent.md`), and its tables (below). A project with no agents is allowed. Deleting a project deletes its agents with their runs and events. It has no archive state.
- **Agent** — a process definition in one project: `projectId` (set at create, never changed), a `name` (unique within its project, case-insensitive), markdown `instructions` for the agent, the step graph, an operator-set `metadata` bag, context `files` (`upload.md`), an optional `schedule` (`triggers.md`) and a `version` int. There is no archive state; an agent is deleted. Authored in the assistant (`assistant.md`). A tenant starts with none; new-tenant setup would go in an `AppEvents.TenantCreated` listener.
- **Form** — a typed start screen for one agent of a project, in its own `form` collection: `projectId`, `agentId`, `name`, `description` and `fields` (the `Field` list, ids unique per form). Authored in the assistant (`assistant.md`), filled in the SPA (`triggers.md`). Deleting an agent deletes its forms. It is no part of the agent's context, so a write does not bump a `version`.
- **Run** — one case of an agent, shown as a ticket on the board. Always created explicitly. A process with no natural cases uses one long-lived run.
- **Event** — a typed, immutable record of something that happened on a run. The append-only event log is the source of truth and the audit record.

References between them are plain `ObjectId`s (no `@DocumentReference`). A run and an event each carry `projectId` beside `agentId`, copied from the agent at creation, so reads by project need no join. Name uniqueness is the unique index alone: a taken name surfaces as `DuplicateKeyException`, mapped to a 409 at each surface. The agent's transcript is a separate `agent_session` collection (`hosted-agent.md`) and never replaces the event log.

A run has three areas (`Run.input`, `working`, `output`; value types in `RunTypes`), described under Run data.

## Event types

| Event | Written by | Purpose | Can move the run |
|---|---|---|---|
| `approval_requested` | agent | Asks a human to sign off | no |
| `approval_decided` | human | The decision, with its outcome | yes |
| `elicitation_requested` | agent | Asks a human for structured input | no |
| `elicitation_provided` | human | The answers | yes |
| `elicitation_declined` | human | Closes the request without answers (done another way), with an optional note; the run stays on its step | no |
| `action` | agent or human | Work done or a fact asserted; the only event that carries governed data | yes |
| `exception` | agent | A business-process exception | yes |
| `note` | anyone | A timeline annotation with no effect on state; with `notifyMembers` (agent only) it is also sent to the project's members (`notifications.md`) | no |
| `run_created` | platform | The only way a run opens; carries the input | into the initial step |
| `run_stopped` | platform | The only way a run ends: `DONE`, `CANCELLED` or `ERROR` | no |
| `runs_started` | agent | On the calling run: the called agent, the ids of the runs one `startRuns` call started, and the wait strategy, if any | no |
| `runs_joined` | platform | On the calling run: the wait ended, with each run's outcome and output | no |
| `results_published` | agent | Files already on the run (`{upload_id, label}`) put on the project's Results page; the only record of a result, so deleting the run deletes it | no |
| `timeout`, `assignment` | platform | SLA breach, routing. The types exist; nothing emits them yet | `timeout` yes |

**Governed data rides only the `action` payload**: a `working` patch (data `set` / `set_once` / `unset`, `add_files`), an `output` patch (the same, plus `remove_files` and `text`) and `checklist_ticks`. The agent owns governed state. A human gives input (a decision, answers, a note); a decision carries no data patch, because a human writing transition-gating state is the wrong control boundary. The one human data-entry path is `runs.submitData`, which records a HUMAN `action` with a working patch.

A transition is a field on the event that caused it (`transition_to` plus a snapshot of that step's label), not an event type of its own. An `exception` that also moves the run stays one event. The step a run left is the previous transition's target, so it is not stored twice.

Every event also carries `source` (who wrote it) and `owner` (whose step it happened in), both one of agent / human / platform, and `in_response_to` on a response.

## Write surface

There is no external event API. Every writer is in-process (the SPA's RPC procedures, the hosted agent's tools, the assistant's tools, the dev seeder) and goes through `EventIngestService`, which wraps a transactional core in `RunService`:

- `ingest` — `action`, `exception`, `note` and the platform events. Request, response and lifecycle payloads are refused here.
- `openRequest` — records a request and opens the run's wait.
- `answerRequest` — records the response, applies its optional transition, clears the wait.
- `stopRun` / `resumeRun` — the run lifecycle (`run-orchestration.md`).
- `startChildRuns` — an agent's call to another agent (`triggers.md`).

Every recorded event publishes `HitlEventRecorded` once, after commit, from the single insert path `RunService.recordEvent`. The run loop, the nudge stream, Knock and analytics all listen to it.

**Concurrent writes to one run.** Each write is one transaction: resolve, validate, insert, apply. Two writers collide as a Mongo `WriteConflict`; the write is retried only when the error is labelled `TransientTransactionError` (rolled back for certain). The retry runs against fresh state, so the state guards decide it and the loser gets a 409, never a duplicate record. `UnknownTransactionCommitResult` is not retried: a visible error is better than a silent duplicate in an audit log. Events carry no idempotency key; trigger deduplication sits before run creation (`triggers.md`).

**A rejected event is a structured error, not a 500.** It names the check that failed (illegal transition, validation), so the agent can correct the call.

## Run data

- **Input** — `{data, files, text}`, set by `run_created` and never written again. The same shape on every start path (`triggers.md`). The text is the starter's request and has the starter's authority; data and files are data, not authority. There is no run-instructions field.
- **Working** — `{data, files}`: the agent's own state. A human's data (`runs.submitData`, `FileField` answers) lands here too.
- **Output** — `{data, files, text}`: the result. Only the agent writes it, at any time while it acts; a run with no output is valid. Output text: null in a patch = unchanged, `""` = cleared, else it replaces the whole text.
- There are no per-step snapshots of the data; replay the log for a point in time.
- **Status** — `RUNNING` / `WAITING` / `DONE` / `CANCELLED` / `ERROR`. Status says what the run is doing; the step says where it is. The business outcome of a `DONE` run is the `group` of its closing step, not a status.
- **One open request per run** — a second request while one is unanswered is a 409. `waiting_since` is set exactly while the run is `WAITING`; the inbox order and the SLA clock come from it.
- **Files** — `[{upload_id, label}]` per area, never held in a data bag (`upload.md`). A label is in one area at a time across working and output: adding it to one removes it from the other, and a move keeps the upload id. Input files are separate. A person's file cannot take the name of an output file.
- **Checklist state** — advisory. A step's checklist template is copied onto the run when the run enters the step, so entered steps keep a fixed snapshot and template edits reach only steps not yet visited. Ticks are check-only. Transitions never look at the checklist.
- **Join** — `join: {started_event_id, strategy, run_ids}` while the run waits for runs, else null (`run-orchestration.md`).
- **Child outputs** — `child_outputs: [{run_id, output}]`, the outputs of the runs it waited for, with the files as this run's own copies. Not on the wire. `_0006__ChildOutputs` set `[]` on older runs.
- **Origin** — a sealed `@RpcUnion`, one arm per start path: `ManualOrigin`, `ScheduleOrigin`, `WebhookOrigin{idempotency_key?}`, `AgentOrigin{parents}`, `FormOrigin{form_id}`; set at creation (`triggers.md`) and stored with `_class`. `parents()` is the call stack of an agent-started run, `[{run_id, agent_id}]` nearest first; empty for every other arm. `parents[0].run_id` is indexed (`parent_run`, `_0007`): a run's children are the runs whose nearest parent it is.

## Agent steps

Every agent has a step graph: an ordered list of steps, each naming the steps reachable from it. A new agent gets `Ready` → `In Progress` → `Complete` / `Error`.

- A step is `{id, label, owner, group, exit_ids, instructions, checklist}`. `owner` is agent / human / platform. `group` is the board grouping: `READY` / `IN_PROGRESS` / `COMPLETE` / `FAILED`.
- A step with no exits is terminal. Terminal steps, and only those, are in group `COMPLETE` or `FAILED`.
- `id` is an opaque 4-character hex string that never changes; `label` is free to edit. A slug made from the label would go stale on the first rename and then mislead the model and the audit log.
- **Structural rules** (`Steps.mkProblems`, a Jakarta constraint, so they run at the IO boundary and on every Mongo write): at least one step, unique ids, every exit resolves, a non-terminal initial step, and no cycles. Unreachable steps are allowed.
- **Transition check** — the target must be one of the current step's exits, else a 409. All transitions pass through `RunService.resolveTransition`, inside the ingest transaction.

Not in the step model, on purpose: guards and conditions, entry and exit side effects, timers, nested or parallel steps. Entry and exit gates, checklist-gated transitions and per-step tool allowlists are deferred; they would attach to the edge and be checked at `resolveTransition`.

### Definitions change in place

There are no revisions, no snapshot per run, and no draft state. Runs read the live definition, and the agent takes in an edit at its next turn.

- **Remap** is the one safety rule. An edit that would strand a live run (its step deleted, or left with no exits) must name a replacement step for each stranded step, or the whole edit is refused with a 409. Each moved run gets a PLATFORM `action` event.
- **`version`** tells the hosted agent its cached copy of the agent is stale. It goes up on name, instructions, steps, metadata and file writes, and is not audit. The project has its own `version`, which also goes up on a connection binding. A scratch pad write does not move it.
- **Shared context** — the agent's instructions add to the project's. For the same metadata key the agent's value applies; nothing merges the two bags, the prompt shows both. The file and metadata rules for both owners are in `ContextService`.

A run can still end up on a step the graph no longer declares (`known-issues.md`).

## Project state written by agents

Two stores that every agent and run of a project writes, apart from the authored definition. Neither is recorded in the event log.

- **Scratch pad** — agent-written state shared by every agent and run of the project (counters, last-seen values, locks), separate from the authored `metadata`. One atomic Mongo update per write (`AtomicPatch`, `ProjectService.patchScratchPad`): `set`, `setOnce`, `unset`, `inc`, `append`, `addToSet` on top-level keys only. `setOnce` is all or nothing, so it works as a lock. A write that could pass the cap is refused; an unset-only write always passes. Not recorded in the event log. `AtomicPatch` is built for reuse by table rows (#102). Request writers' load-edit-save can put an old pad back (`known-issues.md`).
- **Tables** — `Table` (own collection `table`, name unique per project): named, agent-written records (seen listings, approved watches), one `TableRow` per record (`tableRow`). Every agent of the project writes every table. A row is a free JSON `data` object of at most 8 KB, keyed by the text value of the table's `keyField` (copied to `key`, unique per table; a number key is refused so `123` and `"123"` are never two rows). Rows may differ: `fields` lists every top-level name written since the rows were last cleared, first seen first. The key field cannot change while the table has rows. `TableService` (`domain/data`) is the one checked path for the agent, the assistant and the SPA. Insert, upsert and update take a batch (`insertRows`, `upsertRows`, `updateRows`): every row is checked first and the batch runs in one transaction, retried on a conflict with another write to the table, so a bad row writes nothing and its error names the row; the one-row tools are batches of one. Upsert replaces a row's data whole; `updateRow` is the `AtomicPatch` path on one row's fields and cannot touch the key. Find is an aggregation (scope match on the table's own `tenant` and id, `$replaceRoot` to `data`, then the caller's filter, sort, limit and optional `fields` inclusion), because the tenant aspect does not cover `aggregate`; the filter takes an allowlist of query operators only. Aggregate runs the caller's pipeline on the same scope stages, then a server `$limit`: 100 for the tools, 10,000 for the sandbox (`RowCap`, which also sets find's default and cap). The pipeline may use only `$match $group $project $sort $limit $count $unwind`, and `$out`, `$merge`, `$where`, `$function` and `$accumulator` are refused at any depth, so it can neither write nor reach another table: a join is two calls. `$range` and `$reduce` are refused too, as they build big values from nothing. Find and aggregate run with a 5 s `maxTime` and disk use denied, so a big `$group` or `$sort` fails at Mongo's memory limit. Table definition changes send `ProjectChanged`; row writes do not, and are not events. Deleting a project deletes its tables and rows.

## Request payloads

Both request events share a display envelope: `summary` (short markdown), `key_value_context`, `attachments` (ids of files already on the run) and an optional `recommendation`. Types: `RunTypes`; wire form: `rpc-fe-be.md` (JSON wire).

- **Approval** — the recommendation is one outcome bid with confidence and rationale. The decision carries an `Outcome` `{type, note?, reason_code?}`, with `type` one of `APPROVE`, `REJECT`, `EDIT_AND_APPROVE`, `ESCALATE`, `REQUEST_MORE_INFO`. A human's edit is described in `note`; there is no structured edited payload. The decision also copies in the request's recommendation, so override rate is a query on one collection.
- **Elicitation** — the request carries a form of `fields` and optional per-field recommendations, which also pre-fill the form. The response carries `answers` (field id to value) and any uploaded files, or is a decline with an optional note; the agent reads the note next turn and carries on.
- **`Field`** — a sealed `@RpcUnion` with eleven arms: `Text`, `TextArea`, `Number`, `Slider`, `Select`, `Multiselect`, `DateField`, `Time`, `DateTime`, `Switch`, `FileField`. Each arm checks its own declaration; `HumanInputService.validateAnswer` checks answers against it. Date and time answers are ISO strings with no zone: they are form input, not instants. `DateField` and `FileField` have those names to avoid the JS `Date` and `File` built-ins in the generated TS.

The two shapes are different on purpose. An approval is a record of accountability; an elicitation is data provenance.

## Authority

The decision event has a slot for a snapshot of the decider's authority tags (a flat set of named tags on a user, not a hierarchy), frozen at decision time. Nothing fills it yet. Multi-approver rules and escalation thresholds are meant to be approval policies (data on the request), not workflow-engine features.
