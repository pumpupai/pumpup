# RPC — our FE↔BE surface

How the SPA and the backend use the RPC framework, jrpc ([jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md)). Served at `/rpc/{prefix}.{method}` (surface `spa`), behind the SPA JWT auth chain (`auth.md`). The generated `frontend/src/rpc/generated/types.ts` is the reference for every input and result shape; this file says what each group is for.

## Backend

- Endpoints are `@RpcEndpoint` `@Service` beans in `pumpup.io.rpc`; DTO records in `pumpup.io.rpc.dto`.
- The binding is `jrpc-spring`, wired by Spring Boot auto-configuration. RPC shares the MVC message converters, so a global Jackson change changes the RPC wire. The generated client expects camelCase; scope any other naming per type (JSON wire, below).
- A sum type is a sealed interface of records marked `@RpcUnion`, which becomes a TS discriminated union. In use: `Event.Payload` (the FE switches on `payload.type`), `RunTypes.Field`, `Run.Origin`, `Nudge` and `ChatLine`.
- A procedure with no result returns `CommonDto.Unit`.
- Core throws domain exceptions. The `rpcExceptionTranslator` bean (`RPCConfig`) maps them to RPC 4xx errors; it is the RPC twin of `ApiExceptionHandler`. Run, event and queue rows carry `projectId`.
- Admin procedures use `@RequiresRole(Role.ADMIN)`. The dispatcher calls the proxied bean, so method security applies; a denial is a 403.
- Project, agent, run and request procedures call `ProjectAccess` on their first line (`auth.md`). Below, "member" and "owner" are project levels. A list with no project filter returns only the caller's projects.

## JSON wire

One Jackson mapper, one convention, for the SPA RPC (`/rpc`) and the assistant's tool inputs and results. Settled to let domain value types (`RunTypes.*`, `Types.Attachment`) travel unannotated instead of forcing DTO mirrors.

- **camelCase field names** — Jackson's default. Never set a property-naming strategy; never annotate a record with `@JsonNaming`. (`agentName`, `keyValueContext`, `transitionToLabel`, …)
- **UPPER_SNAKE enum values = the Java `name()`** — Jackson's *and* the RPC codegen's default. **Never annotate an enum** with `@JsonValue`/`@JsonCreator`; bare enums are correct. (`APPROVE`, `EMAIL`, `READY`, …) Bad tokens surface as `validation_failed` 400 via the boundary handler. (`@RpcUnion` `type` discriminators are the PascalCase arm simple name — not an enum.)
- **Absent/null JSON collections + maps deserialize to empty** — one global config-override (`JacksonConfig`, a `JsonMapperBuilderCustomizer`) scoped to `List`/`Set`/`Map`/`Collection`. Nullable scalars/strings stay null. Replaces every per-field `@JsonSetter(nulls = AS_EMPTY)`.
- **Non-null record components are enforced on read** — a null in a non-`@Nullable` component of a `@NullMarked` `pumpup` record is rejected `validation_failed` 400 on both wires (`RequireNonNullRecordsModule`), via the `JspecifyNullability` predicate — catching what an untyped caller would otherwise slip through. Deser-time only: internal construction + Mongo read-back are NullAway's job.
- **Domain value types travel on the wire directly** — `RunTypes.*` and `Types.Attachment` (Attachment, Outcome, OutcomeType, Field + its arms, …) serialize identically on MCP and RPC. No 1:1 DTO mirror, no hand-rolled mapper. Jackson-only anyway — Spring Data Mongo persists by field name / enum `name()` independently.
- **One exception to "no Jackson annotations"**: `Field` carries static `@JsonTypeInfo`/`@JsonSubTypes` (the same shape `RpcUnionJacksonModule` synthesizes, so the wire is unchanged) because victools reads only static annotations when it generates the agent's tool schema. A new `Field` arm must be added to `@JsonSubTypes` or it silently vanishes from that schema.

Any external integration with a fixed casing (e.g. snake_case) uses a scoped private mapper, never a global naming strategy (which would flip the RPC/SPA wire the codegen'd TS client expects).

Where it lives:

- `JacksonConfig` (`pumpup.infra.config`) — the global collections-default-empty customizer. Augments Spring Boot's auto-built primary `JsonMapper`, so `ObjectIdJacksonModule` + `RpcUnionJacksonModule` stay wired. `ObjectIdJacksonModule` and `RequireNonNullRecordsModule` (the non-null read guard) are not beans: `META-INF/services/tools.jackson.databind.JacksonModule` lists them, and Boot's mapper and Spring AI's own mapper both load that file. `JspecifyNullability` holds its predicate.

## Live — `live.watch`

The tenant's nudge stream: one subscription per tab, for the life of the tab. It emits `Nudge` values that hold ids only: `Run{agentId, runId}`, `Agent{agentId}`, `Project{projectId}`, `Billing{}`, `McpConnections{}`. The one exception is `Toast{kind, projectId, title, path}`, a request or exception toast. The TanStack cache stays the single store; the FE turns each nudge into invalidations (`frontend-arch.md`). There is no replay.

`NudgeService` is an in-process registry of subscribers per tenant, fed after commit by `HitlEventRecorded`, the project and agent events, `RunDeleted`, `BillingChanged`, `NoticeRaised` (`AppEvents`) and `McpConnectionActivated`. Every write site that changes what a tab shows must publish one of these. Nudges are batched: one distinct set per second at most. A context shutdown interrupts every stream, so a restart or deploy does not wait on open tabs.

## Procedure groups

- **`hitl.*`** — `decide` and `provide` are the human answer path (`HumanInputService`, then the atomic `answerRequest`). One answer per request: a second is a 409. Elicitation answers are checked against the request's declared fields. `requestDetail` returns one request and whether it is still pending.
- **`events.list`** — the general read over events, filtered by project, agent, run, type, source and time range; newest first; offset pages (50 by default, 200 at most). It serves the Logs page and the run timeline. Each row carries the typed payload and the acting user's display name.
- **`runs.*`** — `list` (optional project, agent and status filters), `get`, `create` (takes the input `data`, `text`, `files`; the run's agent loop starts at once), `submitData` (a HUMAN `action` on working data and files), `submitForm` (member of the form's project; starts a run from a form's answers, `triggers.md`), `cancel`, `resume`, `delete` (owner). A run's name cannot change.
- **`projects.*`** — `list` and `get` return each project with its agents nested (id, name, schedule), so the SPA needs no agent list; `get` also returns the owners, the members, the shared context (instructions, metadata, files, bound connection ids) and the project's forms with their fields and its tables (name, description, key field, fields). There is no other form read and no form write: forms are authored in the assistant. `tableRows` (member) is one page of a table's rows, newest first by creation, with the total; `results` (member) is one page of `results_published` events (agent and date filters), a row per file with its resolved upload, agent and run names, a file whose upload is gone left out, and `total` counting publishes; tables are authored in the assistant and written by agents. `create` (any user, who becomes the owner), `update` (owner; name and icon, partial), `attachFiles` / `detachFile` (owner), `addConnection` / `removeConnection` (owner; one bound connection id), `delete` (owner; cascades agents, runs and events). Members: `listMembers` (member), `listCandidates` (owner; the org's active users), `updateMembers` and `updateOwners` (owner; owners stay members, a removed member leaves the owners, and the last owner cannot be removed). `slackToken` (owner; `notifications.md`). Admin only: `listAll` (every project with its owners' names) and `takeOver` (adds the caller to the owners) (`auth.md`).
- **`agents.*`** — `get`, `update` (name and instructions), `attachFiles` / `detachFile`, `delete`, `setWebhookEnabled` and `setWebhookAuth` (all owner). There is no create, and no workflow, metadata, schedule or connection write: those are in the assistant (`assistant.md`). `get` returns the webhook token (null = off) and its mode without the secret; the FE builds the URL from `system.info.backendDomain` (`triggers.md`).
- **`assistant.*`** — `send` (subscription, member; one turn on the project's chat with the message's uploaded files, by a turn id the page makes, so a reconnect attaches again: a `ToolCalled` line per tool call, then `Replied`, `Stopped`, or `Failed` for any refusal or error, such as another turn running on the project), `history` (member; with the running turn's id, for a reloaded page or another tab to attach) and `stop` (member; stops the project's running turn) (`assistant.md`).
- **`system.*`** — `info` (version, the caller's user and tenant ids, `backendDomain`; fetched at boot, and the call that provisions a first-login tenant), `notificationToken` and `slackToken` (admin) (`notifications.md`).
- **`billing.*`** — `status` (`BillingOperations.BillingStatus`, read-only; `billing.md`).
- **`mcpConnections.*`** — `list`, `providers` (the MCP servers we list; HTTP-cached), `connectStart`, `connectWithHeader`, `connectWithoutAuth`, `reconnect`, `replaceHeader`, `disconnect` (`mcp-client.md`). `connectStart` returns the new connection's id and the provider consent URL, `reconnect` the URL; the SPA opens it in a popup.
- **`skills.*`** — `list` (any user; each catalog entry with `enabled`, then the custom skills), `setEnabled`, `addCustom` (repo URL and skill name; a decline is a validation error the modal shows), `removeCustom` (admin) (`skills.md`).
- **`secrets.*`** — `list`, `create`, `rotate`, `delete`; a value is never returned (`secrets.md`).

Two codegen rules shape the DTOs: every procedure takes one record as input (so a bare string or enum gets a wrapper record), and a type name must be unique on the wire (so `BillingStatus` and `ConnectionStatus`, because `Run.Status` owns `Status`).

List procedures have no pagination, except `events.list` (`known-issues.md`).

## HTTP caching

`WebConfig` gives a few queries the same answer for every caller (today `mcpConnections.providers`) `Cache-Control: public, max-age=21600`, and leaves them out of the build-hash header. Move to an annotation when a second query needs it.

## Codegen

- The APT processor runs on `mvn compile -pl backend -am` and rewrites `frontend/src/rpc/generated/`.
- The generated files are committed, so a first clone runs the frontend without Maven. Commit the generated diff with the backend change; never edit `generated/` by hand.
- CI regenerates the stubs and fails on a difference (`test-backend.yml`).

## Frontend

- All backend data goes through the generated hooks: `rpc.<prefix>.<method>.useQuery()` / `.useMutation()` / `.useSubscription()`. Queries and mutations sit on TanStack Query; subscriptions use `@microsoft/fetch-event-source`. After a mutation, `rpc.<prefix>.<method>.invalidate()` refreshes the queries that depend on it.
- One exception: upload and download (`/rest/uploads`) is plain REST, wrapped in TanStack by `hooks/uploads.ts` (`upload.md`).
- Auth: a Clerk bearer token, fetched for each request and each SSE attempt (`runtime.ts`, [jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md)). A 401 redirects to sign-in.
- Vite dev proxies `/rpc` and `/rest` to the backend.
