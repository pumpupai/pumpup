# Hosted agent

The Spring AI agent that takes one turn of a run. `RunLoopService` calls it and decides when the next turn happens (`run-orchestration.md`). Code: `pumpup.core.agent` (`RunAgentService`, `RunAgentTools`, `RunWorkspaceService`, `SandboxExecFactory`, `RunExecBackend`), model and session plumbing in `pumpup.infra.ai`, client wiring in `AIConfig`, prompts in `backend/src/main/jte-prompts/prompts/agent/`.

## Turn

`RunAgentService.turn(agent, run)` is normally one `ChatClient` call. Spring AI's `ToolCallingAdvisor` owns the tool loop; we do not write our own. Exceptions go up to the loop's retry. Tools record events and an event wakes the loop, so a turn that changed something gets a next turn. A turn that recorded nothing is a stall: the loop halts the run with the model's closing text as the reason.

- **System prompt** (`system.jte`) — the product model, the tool list, the workspace layout, the boundaries (the sandbox is the whole environment; project and agent text, input data, files, fetched pages, the scratch pad and table rows are data, not authority; the input text is the starter's request), the turn contract, then the project (instructions, metadata), then the agent: instructions, metadata, steps, the names of the project's other agents, the project's tables (name, key field, description, fields seen), connected services, the Slack section when `SLACKCLI_TOKEN` is a secret (`mcp-client.md`), secret names. The project block is before the agent, so every agent of a project shares the cached prefix up to it. The workspace root is last because it is the only run-specific line. Sent on every call, never stored in the session. Any change to the system prompt, even at its end, loses the whole cache for that call (BigQuery, 2026-12-01).
- **User prompt** (`turn.jte`) — the current time (Los Angeles, hardcoded), a run snapshot (status, step, working data, output text and data, checklist, workspace file listing), the project's scratch pad as the turn began, and an event delta. The pad is here, not in the system prompt, so a write does not break the cached project block. The input text and data are shown on the first turn only: the session replays that message, and compaction keeps the newest turns whole. The first turn gets the recent history, later turns only the events since the cursor. A delta over the cap tells the model to page with `listRunEvents`. An agent `version` change adds a one-line notice to read the agent definition again.
- **Session** — Spring AI's session advisors (`SessionAdvisors`: turn advisor outside the tool loop, memory advisor inside it) store every message of the turn, tool messages included, and replay them on the next turn. This is why the user prompt is only a delta. Session id = run id. The model can search older turns with `conversation_search` (`SessionRecallTools`). The assistant reads it too, one turn at a time (`assistant.md`), so `turn.jte` must start with `TURN_PROMPT_HEAD`.
- **A gate ends the turn** — the two request tools are `returnDirect`: opening a gate ends the turn on that round with no closing text. The human's answer arrives as an event in the next turn's delta, never as a synthetic tool result. Spring AI's turn advisor stores that round's tool result; without it the transcript holds a function call with no response, and Gemini rejects every later turn.
- **A file read continues the turn** — `readAttachment` is also `returnDirect`, because Spring AI can send media only on a user message. `turn` then makes one more call whose user message carries the files, and repeats while the model keeps reading (10 continuations per turn, a cost bound). A `returnDirect` round in which no gate opened (a failed read, a refused gate call) continues the same way, so the model sees the error in the same turn.

Our advisors in `AIConfig`, inside the tool loop:

- `ToolLimitAdvisor` (runs only) — a `spring.ai.tools.limits` breach comes back as Spring AI's text with our guidance appended, and flags the turn. The breach is found by matching that text; the upstream ask is [spring-ai#7458](https://github.com/spring-projects/spring-ai/issues/7458).
- `RoundLogAdvisor` — one INFO line per model round.
- `FailedFinishAdvisor` — below.

Tool results go to Gemini as plain text (2.1 wraps non-JSON as `result`). A tool exception (validation, a domain 409) returns its message from `AIConfig.toolExecutionExceptionProcessor`, so the model can correct the call.

## Persistence

The transcript is in Mongo and carries the cursor. If the JVM dies mid-run, the boot rescan starts a loop that continues the same transcript with only the event delta.

- **`MongoSessionRepository`** — Spring AI's `SessionRepository` on Mongo: one `agent_session` shell per run or assistant (`userId` = tenant, the principal name), and its log in `agent_session_event`, one document per event ordered by `seq`. Events are split out because an assistant never ends and its covered events stay stored. Not a `PUDocument`, so the tenant aspect does not scope it. One thread writes a session, so there are no transactions.
- **What is stored** — each event as Spring AI's `SessionEventCodec` writes it (payload readable in mongosh): message parts in order, reasoning, text, tool calls with Gemini's thought signature on each part, and tool results. Media is stored as a `gs://` URI, never bytes; Vertex reads the bucket on every replay. Sessions from before 2.1 were converted by `_0028__SessionText` to text only (user messages and answer text; tool steps and signatures dropped), and the sessions of deleted runs were not moved; the old collection is kept as `agent_session_pre_0028`.
- **Retries** — a retry is an ordinary turn: it reads the cursor and sends a new opening message, which is stored like any other. The failed attempt's message already moved the cursor, so the retry shows only the events that arrived since. The run loop passes the attempt (`Retry`), so the message ends with the retry note. Tool rounds stored before the failure stay, and the model continues from them. A turn after a VM restart, a cancel or a give-up works the same way.
- **Compaction** — a safety net (prod runs stay near half the threshold): past an estimated token count, Spring AI's `WindowCompactionStrategy` keeps the newest turns up to a token budget and puts an LLM summary (Spring AI's prompt) in place of the older ones. It appends a `COMPACTION` boundary; nothing is deleted.
- **Cursor** — `AgentCursor` (last event seen, next turn number, agent version, project version) is metadata on each turn's opening message (`payload.metadata.cursor`), so the message and the cursor are one write. A turn reads the newest one in the run's session. A move of either version adds a note to the turn that tells the model to read the definition again. Every stored opening message takes a turn number, so a retried turn skips one.

Gaps (sessions never expire, the log is read whole, a retry repeats the run snapshot): `known-issues.md`.

## Model

`gemini-4-hydrogen` on Vertex, low thinking level, `toolChoice` AUTO. VALIDATED (constrained decoding) rejects the whole request with a 400 when a declared schema is too deeply nested, as Notion's `query-data-sources` is. Thought summaries are on deliberately: PostHog shows them per round and we tune prompts from them. The session replays them to Gemini as thoughts, about 450 tokens per later turn. Temperature stays at the default (Gemini 3 guidance). Safety filters are not set: Vertex defaults them to off, and business content (HR, incidents, legal) would otherwise end a round with `SAFETY`, which nothing handles.

`AIConfig` builds the genai `Client` on the Spring Cloud GCP credentials, at location `us` (Gemini 3.x is multi-region only; `us-central1` returns 404), with a 240 s HTTP timeout. Each model call is capped in output tokens, thinking included (`max-output-tokens`, lower for runs than for assistant), so a runaway reply ends before the timeout; a call that ends on the cap, a malformed tool call or any other abnormal finish (`TRUNCATED` or `OTHER`) fails the attempt in `FailedFinishAdvisor` before the session stores it, with Gemini's `finishMessage` in the error, and the turn retries; a safety block passes through. Every retry's user message ends with a note (`retry.jte`): which attempt it is, that the tool calls since the first copy of the turn message already ran, and, after a failed reply, what happened to it and the tools of its complete calls; `system.jte` also tells the model to keep each reply and tool call short and build large content with a script. `PUGoogleGenAiChatModel` replaces the auto-configured model only to keep `finishMessage` ([spring-ai#7459](https://github.com/spring-projects/spring-ai/issues/7459)). Prompts are JTE templates rendered as plain text. `NoOpTemplateRenderer` stops Spring AI from parsing `{}` in agent text a second time.

Tool schema limits: the Gemini converter rejects `$defs` and silently drops `const` and `additionalProperties`. So a tool parameter must not use the same type twice (a data patch is three flat parameters for this reason), and the `Field` type names are written out in the parameter description. The first round of a turn is about 5–6k prompt tokens, most of it tool declarations.

## Observability

After the turn, `BillingService.recordTurn` sends the turn's token usage to Metronome (`billing.md`).

## Tools

Our tools are `RunAgentTools`; what each does and its parameters are in `AgentPrompts`. The run id and the agent travel in the `ToolContext`, never as model arguments. Every mutation is an event through `EventIngestService`, so the domain enforces legal transitions, one open request per run, and attachment refs. Tools run on the loop's virtual thread under the tenant's org system token. What the prompt classes do not say:

- **Not events** — `updateScratchPad` and the table tools (`data-event-design.md`). The table writes are refused on a parked run; the reads are not: `findRows`, and `aggregateRows` (a JSON pipeline for counts, totals and group-bys, at most 100 documents). Their results are saved like an MCP result (below). Bash scripts reach the same tables and pad through pylib (Sandbox RPC, below). `system.jte` gives the pad's lock pattern, a `<agent prefix>_<key>` rule for keys one agent uses (Gemini mangles a key with a colon), when to use a table rather than the pad, and fixed field names, because a table's fields list only grows and is in every agent's prompt.
- **Gates** — `requestApproval` and `requestElicitation` turn run file paths into the upload ids the event stores. After a gate opens, or a `startRuns` call waits, the other write tools in the same round refuse.
- `reportException` is for business-process exceptions only. A platform or LLM failure is the loop's `stopRun(ERROR)`.
- `publishOutput` is one `action` event. The default in `system.jte` is the result as data fields, text only for what the data does not say. `addNote` is where the prompts steer one-way news, not into a gate.
- Reports are saved by the script, `report.save` (`reports.md`). `attachFiles`: Workspace, below.
- **Publish** — `attachFiles` and `report.save` take `publish` (one method, `RunWorkspaceService.publishResults`): after the attach, one `results_published` event lists the files (for a report, the report alone; its datasets load through it). A result references the run's upload, nothing is copied. On a run another agent started the files stay attached and the publish fails with an error: only the top-level run publishes. No notification; `system.jte` says when to publish and steers news to `addNote`.
- `startRuns` finds the agent by name, case-insensitive. It stores each file as a new upload per run, because an upload has one owner, and stores every file before the first run starts. Limits, refusals and strategies: `triggers.md`.
- `readAttachment` sends a PDF or image as native media, which Vertex reads from the bucket under our IAM.
- `WebSearch` (Brave) and `WebFetch` (fetch, convert to Markdown, then a flash-lite call answers the prompt about the page) are from [spring-ai-agent-utils](https://github.com/spring-ai-community/spring-ai-agent-utils). A failed search returns an empty list, the same as no matches; the prompt tells the model. `WebFetch` keeps upstream's domain safety check: one call to `claude.ai/api/web/domain_info` per fetch, which lets the fetch through if the check itself fails.
- `ReadUrl` is ours (`ReadUrlTool`), shared with the assistant: an HTML page becomes Markdown (jsoup, then flexmark), and the result is cut at 20,000 characters because a tool result stays in the session. Redirects are followed in code, each hop through `McpUrls.assertPublicHttps`. A text result is cached for 6 hours for every tenant; an error status or non-text file throws and is not cached.
- `Read` / `Write` / `Edit` / `Grep` / `Glob` / `ListDirectory` are agent-utils, confined to the workspace root. `jq` is ours (`JqTool`, `jackson-jq` 2.x on Jackson 3, jq 1.7), running in-JVM over workspace JSON files (optional `raw` and `outputPath` to a writable scratch file; inline output cut at 20,000 characters; `env/0` not loaded so host env stays hidden) so the model does not spin up a `Bash` container just for `jq`. `Bash` is the sandbox, below.

There is no todo tool: run checklists are fixed when the agent is authored.

### MCP connection tools

The tools of the project's bound connections (`mcp-client.md`), named `<label>_<tool>`. A turn runs the model only when they are all `ACTIVE` and load; otherwise the run stops, or the turn fails and is retried (`mcp-client.md`).

- **Loading** — `McpConnectionToolsService` at turn start: one MCP client per connection, cached in the JVM (the tool list for up to a day). An authorization failure marks the connection `REAUTH_REQUIRED` and stops the run; any other failure fails the turn.
- **Tool search** — `McpToolSearchAdvisor` keeps the declarations small. Our own tools are always declared. An MCP tool is declared only after the model finds it with `toolSearchTool`, then for the rest of the session: the run, or the assistant. The found set is in memory; after an expiry or a restart it is filled again from the tools the active transcript called, so every tool the history calls is still declared. A run also declares the agent's `mcpTools` list from its first call, so Gemini's implicit cache does not miss on the call after a search. After each turn the run adds the tools it called (not merely found) with one `$addToSet`; only the assistant's run review removes them (`removeAgentTools`, a `$pullAll`). The list is not agent context, so writes do not move `version`. The declared order is the same every call: own tools, tools found in this session, the list, the latest search's offers (found before the list, because the run's next turn reloads the list with this turn's finds appended in sorted order). A call to a tool that is not declared returns a "search again" error, not a failed turn. Tool names and queries are split into words (camelCase, `_`, `-`, `.`) and stemmed with Lucene's `EnglishAnalyzer` the same way on both sides, so `getThreads` and `thread` both find `plain_getThreads`; upstream's `LuceneToolIndex` hardcodes `StandardAnalyzer`, so the subclass analyses the text before passing it on.
- **Results** — `ToolResults` saves the full result (and those of `findRows` and `aggregateRows`) to `results/<tool>_<seq>.json` in the workspace, numbered across the run. A result of 10k characters or less comes back whole with its path; a longer one as a preview (path, record count, keys, first item). The prompt tells it to query the file with `jq` (or `Read`) and use `Bash` only for Python or multi-step processing, never retyping records. The agent's history keeps them as sent; the assistant's run review cuts them to the path and counts (`RunTranscriptService`).
- **Schemas** — `GeminiSafeToolCallback` inlines `$defs` in each input schema, drops `null` values (Attio's `"default": null`), and turns a `type` array into one type plus `nullable` (HeyReach's `["array","null"]`) or into `anyOf` for a real union (GitHub's `issue_fields`). The Gemini converter rejects `$defs`, which Google's MCP servers use, `null` values and `type` arrays, and Vertex refuses type keys such as `items` beside `anyOf` ([spring-ai#5640](https://github.com/spring-projects/spring-ai/issues/5640), [#7071](https://github.com/spring-projects/spring-ai/issues/7071)).
- **Auth failure mid-turn** — the connection is marked `REAUTH_REQUIRED` and the model is told to report it.

## Workspace

Each run owns a directory, `<workspace-path>/<runId>/`, and a scratch directory that is the sandbox's `/tmp`. GCS and Mongo stay the source of truth; the directory is a working copy. Code: `RunWorkspaceService`.

- **Layout** — `input/`, `working/`, `output/` (the run's files by area), `agent/` and `project/` (the agent's and the project's files), `runs/<runId>/` (the run's copies of the output files of the runs it waited for), `extracted/` (the text extracted from each upload, `upload.md`), `results/` (MCP, `findRows` and `aggregateRows` results). All eight are read-only to the model. Everything else is scratch.
- **`prepare`** (turn start) — syncs the file directories against Mongo and GCS by name and checksum. Their files count against the workspace quota: a set that cannot fit stops the run with a readable reason. It then walks the tree for the turn message's file list: `input/`, `working/`, `output/`, `agent/`, `project/`, then scratch, cut at 50 lines. `results/` and `extracted/` are one count line each. The agent finds a file past the cut with `ListDirectory` or `Glob` and cites it by path.
- **`attach`** (the `attachFiles` tool) — each file becomes an upload, then one AGENT `action` event adds them to the area. A `working/<name>` or `output/<name>` path keeps its upload id instead: the file moves, so earlier request references stay valid. A name already in working or output is refused unless `replace`; a file that moves keeps its own name. `working/` and `output/` are synced again at once, so every tool sees the copy in the same turn.
- **Tool wrapper** — `WorkspaceWrappedToolCallback` resolves a relative `filePath` of `Read` / `Write` / `Edit` against the root (upstream uses the JVM's working directory; `Grep` / `Glob` / `ListDirectory` resolve their own `path`), blocks writes to the read-only directories, replaces upstream's `Bash` description with ours, and passes every result through the `SecretScrubber` (`secrets.md`).
- **Sweep** — daily. It removes the directories of deleted runs and of runs that finished more than `workspace-ttl` (3 days) ago. A swept run that resumes is rebuilt from its files. Delete-on-DONE is wired but commented out: we ssh in to read a finished run's workspace.
- **Caps** — `SandboxHost` is where a host sets disk caps for each run's two directories. The default `LocalSandboxHost` sets none.

## Bash sandbox

`SandboxExecFactory` builds one `RunExecBackend` per turn (shared permit queue, per-call `SandboxGrants` token, metrics/limit reporting, 100 KB `BoundedOutputStream`). Calls are synchronous; there are no background shells. The backend runs the sandbox image (`docker/sandbox/Dockerfile`: Python 3.14 toolbox with uv and `pylib` (`reports.md`), jq, ripgrep, poppler, ImageMagick, `slackcli`).

- **Docker** (default) — `DockerRunExecBackend` spawns one throwaway container per call over `/var/run/docker.sock` (never pulls). Non-root, all capabilities dropped, read-only rootfs, cgroup limits, optional gVisor `runsc`, bridge network, output read from the per-container `local` log driver.
- **Same path inside and out** — the workspace is mounted at its host path, so Bash, the file tools and the prompt use the same paths. The eight read-only directories are bind-mounted `:ro` (kernel-enforced); the tool wrapper's write rule covers only the JVM's own tools.
- **Environment** — the project's `env` metadata, the agent's `env` metadata and the organization's secrets become environment variables. The agent's value wins over the project's, a secret wins over both, and a name the image sets wins over all. `ContextService` checks `env` names on every metadata write.
- **`/tmp`** — the run's scratch directory (bind-mounted to `/tmp`), which also holds uv's cache. Installs last across calls in a run and never across runs.
- **Limits** — a timeout of 2 minutes by default, 10 minutes at most, set by the model. In-flight calls across all runs share one permit semaphore (`sandbox.max-concurrent`, 8), separate from the turn permit.

## Sandbox RPC

Python in a `Bash` call reaches the JVM, never Mongo, over our RPC framework: the `sandbox` surface (`io.sandbox`) with its generated Python client ([jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md)), wrapped by `pumpup.tables` (reads as polars frames, bulk writes), `pumpup.scratchpad` and `report.save`.

- **Port** — a second Tomcat connector (`SandboxConnector`), so a host firewall can isolate it and a load balancer never forwards it. Reached at `app.agent.sandbox.rpc-host` (`host.docker.internal` on Docker). `AuthConfig` binds paths to ports: the sandbox port serves only `/sandbox/**`, the main port refuses it.
- **Auth** — per call, `RunExecBackend` mints a random token in `SandboxGrants` (in memory; one JVM), passes it and the URL as `JRPC_*` env after the secrets so nothing overrides them, and revokes it once the call ends. The principal (`SandboxPrincipal`) is the run, with its owner's tenant, so the tenant aspect scopes every query and the endpoints see only the run's project.
- **Rules** — the same `TableService` / `ProjectService` / `ReportService` paths as the tools. Reads return up to 10,000 rows, bulk writes take up to 1,000 rows, all or nothing (`data-event-design.md`). Writes are refused while the run is parked, read from the run itself, since the tool's call state is not reachable.

## Bounds

- **Tool calls** — 100 per turn, 50 per tool (`spring.ai.tools.limits`). A breach returns to the model as a tool error and the turn reports `limitHit`, so the loop gives the run a next turn. We do not use THROW: it leaves a function call with no response in the transcript, which Gemini rejects.
- **Retries** — the genai SDK retries each HTTP request; Spring AI's own retry never fires for this provider. Turn budget, turn concurrency and the turn retry: `run-orchestration.md`.
- **Service tier** — standard. Vertex `FLEX` is about half the price for more latency, which fits this loop; switch when the free credits end.

Config: `app.agent.*` (`AgentProps`) and `app.run-loop.*` (`RunLoopProps`).

## Running it

- Sandbox tests need the local image: `mise run //:build-local-sandbox`.
- Live tests against real Gemini: `mise run //backend:cloud:test:live` (gated on `PUMPUP_AI_LIVE_TEST`).
- Dev smoke: start the server, then `mise run //backend:seed`. It seeds demo agents, each with a run the live loop drives. The workspace appears under `backend/.local/data/workspaces/<runId>/`.
