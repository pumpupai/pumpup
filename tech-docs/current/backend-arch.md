# Backend architecture

A Spring Boot 4 / Java 27 monolith split across Maven modules under `backend/`. It serves the SPA over our tRPC-style RPC and runs the hosted agent in-process. Auth and tenancy: `auth.md`. Packaging: `build.md`. Commands, conventions and gotchas: `backend/CLAUDE.md`.

## Maven modules

- `backend/common` — shared library (`com.pumpup:backend-common`) consumed by `backend/core`, `backend/cloud`, and the Control Plane (`WebhookHelpers`, `Exceptions`, `Utils`, `Plan`/`Feature`/`Role`, `PlanProps`, `ClerkJwtSupport`).
- `backend/core` — shared domain, core, IO, and platform interfaces (zero cloud SDKs). Owns the core integration test suite (`CoreTestConfig`, `InMemoryObjectStore`).
- `backend/ce` — community edition runnable app (`LocalObjectStore`, `users.yaml` password auth, BYO-LLM, SMTP/Slack notifications).
- `backend/cloud-common` (`com.pumpup:backend-cloud-common`) — HTTP contract (`ControlPlaneApi`, `ControlPlaneTypes`, `ControlPlaneClientFactory`) shared between tenant pods and the private Control Plane. Uses Spring `@HttpExchange` over `/internal/tenant/{entitlements,admins,usage/turns,auth/verify-api-key}` with per-tenant `Authorization: Bearer` tokens, `X-Request-Id`, single-event sync calls, and additive rollouts (no URL versioning).
- `backend/cloud` (`com.pumpup:backend-cloud`) — thin hosted-cloud runnable app (GCP, Clerk JWT validation, Knock, PostHog, and Control Plane proxy adapters; no direct Stripe, Metronome, or Clerk Admin SDKs).
- The Control Plane (private repo) — standalone service and customer billing portal. Implements `ControlPlaneApi` and owns Stripe, Metronome, Clerk admin, and billing portal SSR.

## Config and profiles

- Each build loads two files: core `application.yml` (defaults for every build, plus the shared `test` and `aot` sections), then its own `environments.yml` (cloud, CE, or core's tests), whose values win.
- Profiles: `local` (dev server, cloud tests), `cloud` (deployed tenant pod), `test` (added by test runs), `aot` (image-build training run). The CE build uses no profile.

## Packages

- `pumpup.common` — shared utilities and types
- `pumpup.domain` — domain models, repositories, domain services (MongoDB entities), in packages that follow the product: `project`, `run`, `data`, `auth`, `integration`, `common`
- `pumpup.core` — business logic, including the agent (`core.agent`), the assistant (`core.assistant`) and the run loop (`core.hitl`)
- `pumpup.io` — the edges: RPC endpoints and DTOs, SPA REST (`io.rest`), webhooks, scheduled task entrypoints and admin MBeans (`io.tasks`)
- `pumpup.external` — third-party clients (Knock, PostHog)
- `pumpup.infra` — auth, config, caching, migrations, and the Spring AI plumbing (`infra.ai`: the Gemini model, the session store, PostHog tracing, the model-round advisors)

Layering is `io` → `core` → `domain`, checked by ArchUnit (`build.md`).

- `io` calls a domain service directly when core adds nothing (billing, the conflict retry, AI); it does not wrap a call only to pass it through.
- A domain service uses only the repositories of its own package. It reaches another package, to read or to write, through that package's service, and domain services never depend on each other in a cycle. Work that also needs billing, AI, external systems or the conflict retry goes to `core`.
- A child's delete follows its parent's by event (`ProjectDeleted`, `AgentDeleted`, `TenantDeleted`). `UploadClaimService` is the shared ledger of upload owners: any service claims or releases in its own write.
- ArchUnit checks the layering, the own-package repository rule, and that `domain` has no Spring AI.

## Stack

- **Java 27** with preview features, **Spring Boot 4.1**. Our code uses Jackson 3 (`tools.jackson.*`) at the wire. Jackson 2 still arrives transitively and both coexist.
- **MongoDB** (Spring Data) with **Flamingock** migrations and client-side field-level encryption for sensitive fields (one database per tenant pod; `auth.md`).
- **RPC** (jrpc, `com.pumpup:jrpc-*` from [pumpupai/jrpc](https://github.com/pumpupai/jrpc)) — `@RpcEndpoint` beans with `@Query` / `@Mutation` / `@Subscription` procedures over HTTP/JSON and SSE; the TS client (SPA) and the Python client (sandbox) are generated. Spec: the [jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md); our surface: `rpc-fe-be.md`.
- **Spring AI** with Gemini on Vertex — the hosted agent (`hosted-agent.md`). Prompts are JTE templates. The Vertex client chain is `@Lazy`, so it stays off the boot path. One-shot structured-output calls go through `core.ai.requests` on `structuredClient`; smoke endpoints for the model are in `TestController` (`/web/test/ai/*`, local and test profiles).

## Database

- **Every index is in a migration, not an annotation.** Auto index creation is off, and entities carry a `/// Indexes: see _NNNN migration.` note. `_0001__Initial` holds the single-tenant schema and indexes (applied on every tenant DB); add or change an index in a new migration, never by editing `_0001__Initial`.
- **Caches** — Ehcache through `@Cacheable` by default (regions in `ehcache.xml`). Caffeine only where a cache needs eviction by predicate (`AuthService.authUsers`).
- **Local state** — `backend/.local/{cache,data}`, the same shape as `/var/app/{cache,data}` in the cloud. `cache/` is the Ehcache disk tier; `data/` is the H2 MVStore and the run workspaces. `mise run //backend:clean` wipes it. Ehcache's directory comes from the JVM system property `pu.cache.dir`, because `ehcache.xml` cannot read Spring properties.

### Concurrent writes

How we keep two writers off the same document, as it stands. No `@Version` on any entity, no cross-request locking. The general strategy is an open decision: [#135](https://github.com/pumpupai/monorepo/issues/135).

#### The race

`save()` is `replaceOne` with the whole in-memory copy: every field is written at the value it had when *this thread* loaded, so a stale copy silently overwrites another writer's field (the classic lost update). Two writers on one document only happens where a **system writer** (ticker, agent loop, relay) and a **request writer** (SPA or assistant edit) share an entity. Human-only load-edit-save is last-write-wins, which is fine.

Mongo transactions are snapshot-isolated and **do** abort a write to a document changed since the snapshot (`WriteConflict`, labelled `TransientTransactionError`), but only when the load and the write are in the same transaction. Read-then-write across *different* documents (write skew) is never detected.

#### Current rules

- **System writers use targeted, conditional updates on the fields they own** — `$set`/`$inc` with a compare-and-set filter, never `save()`. E.g. `RunService.fireSchedule` advances `schedule.nextFireAt` with `nextFireAt == <slot read>` in the filter, inside the txn that inserts the run; a schedule edited or removed since `findDue` makes it a no-op (a bare `$set` on a missing subdoc would autovivify a broken one).
- **Request writers use load-edit-save** (`PUMongoRepository.updateById`). Most are autocommit find + replace, so nothing detects a concurrent change. The known window is a request loading an agent before a tick and saving after it, restoring the fired `nextFireAt` (`known-issues.md`).
- **Same-run event writes** — one transaction per write in `EventIngestService`, retried on the `TransientTransactionError` label only (Spring Data can mistranslate the exception, hence the label). Details: "Concurrent writes to one run" in `data-event-design.md`.
- **Project tables** are targeted writes only: a row write is one insert or `findAndModify` on its `(tableId, key)`, and a table's `fields` grows by `$addToSet`, so the definition edits (`$set`) never drop a field a row write added.
- **Write skew** (an edit deleting a step under a concurrent run write) is accepted, not prevented (`known-issues.md`).
- **One JVM** — in-process primitives are the concurrency story; `@Scheduled` runs serially, per-run agent loops are single-threaded per run (`run-orchestration.md`). No leases, no distributed locks.

## Who owns what

- `AgentService` owns the agent definition and the safety of edits to it. `RunService` owns run writes. The step graph is a value type in `ProjectTypes`. Model and reasons: `data-event-design.md`.
- **Validation is in three places**: shape at the IO boundary; the graph's structural rules as Jakarta constraints on the value type, so they also run on every Mongo write; and anything that needs a repository (does this edit strand a run?) in the service, inside the transaction.
- The agent loop: `run-orchestration.md`. The agent's turn: `hosted-agent.md`. Run creation: `triggers.md`.

## Startup and the container

This is a long-lived monolith, so startup time matters only for deploys and auto-heal.

- **Done**: boot profiling, a JVM Leyden AOT cache (trained in CI, shipped as an image layer), targeted `@Lazy`.
- **Deferred**: full Spring AOT and native image. They freeze `@Profile` and `@Conditional`, cost reflection hints, and pay off only with scale-to-zero. Do not reopen without new boot-profile evidence.
- **The container is read-only**, with `/tmp` on a disk-backed emptyDir. A write outside a declared mount fails loudly. Durable state is `/var/app/data` and `/var/app/cache`; `java.io.tmpdir` is the default `/tmp`, and so is the pid file in GCP.
