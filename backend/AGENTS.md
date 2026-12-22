# Backend

Spring Boot 4 / Java 27, serving the SPA via our tRPC-style RPC framework (`/rpc/{prefix}.{method}` over HTTP/JSON, SSE for subscriptions).

> **Doc policy:** notes describing the codebase — architecture, design decisions, implementation detail — go in `tech-docs/current/`, not here. This file is operating instructions: commands, gotchas, references. Java style lives in `.claude/rules/java.md` and loads automatically when you open a `.java` file.

Modules: `pumpup.common` (shared utils/types) · `pumpup.core` (business logic, the agent, the assistant) · `pumpup.domain` (entities, repos, services) · `pumpup.infra` (auth, config, caching, migrations, Spring AI plumbing) · `pumpup.io` (RPC, REST, webhooks, scheduled tasks) · `pumpup.external` (third-party integrations).

A domain service uses only its own package's repositories and reaches another domain package through its service: `tech-docs/current/backend-arch.md`.

Read the relevant one on demand: `tech-docs/current/` holds `backend-arch.md` (modules, stack, db, startup), `data-event-design.md` (the agent/run/event model; deferred agent versioning is [#47](https://github.com/pumpupai/monorepo/issues/47)), `auth.md`, `build.md`, `upload.md`, `webhooks.md`, `rpc-fe-be.md`.

## Scope when Leo works here

When the operator is Leo (`git config user.name` is Leo Anthias), backend work stays mainly in `pumpup.io`: endpoints, DTOs, controllers. Changes in `domain`, `core`, `infra` or `common` stay superficial (a new accessor, a renamed field, a passthrough parameter). Anything more — new or reshaped service methods, entity or repository changes, transactions, auth or tenancy, migrations — stop and ask for Mandeep's feedback on the design first, and name it in the PR body.

## Development commands

### Preferred: JetBrains MCP (when IntelliJ is open)

Same Backend run config the user sees in the IDE gutter, structured error output, maven pre-launch steps included.

- **Compile check**: `mcp__jetbrains__build_project` — structured ERROR/WARNING JSON over main + test sources. Faster and easier to parse than `mvn compile` logs. Default after edits
- **Start (run)**: `mcp__jetbrains__execute_run_configuration({configurationName: "Backend", waitForExit: false})` — returns instantly with `fullOutputPath`. Its `mvn process-resources` pre-step generates `git.properties`; without it the `GitProperties` bean is missing and `UserInfoController` fails to wire
- **Start (debug)**: `mcp__jetbrains__xdebug_start_debugger_session({configurationName: "Backend"})` — same boot path, JDWP-attached, ~1s slower; returns `sessionId` (= `"Backend"` for the singleton case)
- **Wait for boot**: tail `fullOutputPath` with `until grep -qE "Started Backend in|APPLICATION FAILED TO START" <path>; do sleep 2; done` in Bash `run_in_background:true`
- **Stop (run)**: `kill $(cat <repo-root>/backend.pid)` — graceful shutdown; there's no native MCP stop for non-debug. **Stop (debug)**: `mcp__jetbrains__xdebug_control_session({action: "STOP", sessionId: "Backend"})`
- **Pid file**: Spring writes `backend.pid` at the repo root on first boot only — **if it's missing the server most likely isn't running**. Unreliable after a DevTools restart (not re-written), so treat the health endpoint as the source of truth
- **Health / smoke check**: plain HTTP on the slot-derived port — `mise run //:dev:ports` prints it (8080 on slot 0), then `curl -s http://localhost:<port>/actuator/health`. `status: UP` with mongo wired = good. There is no HTTPS listener locally
- **Hot reload**: edit → `build_project` (writes `.class` to `target/classes/`) → `touch backend/target/classes/.reloadtrigger` → DevTools restarts in ~3s. That is the `local` profile's `spring.devtools.restart.trigger-file`, which must sit on the classpath; `.restartTriggerFile` only works for an IntelliJ run config, which overrides the name. A JTE template edit needs `mise run //backend:templates` (the templates are precompiled, no hot reload)
- **Shutdown delay**: after `kill`, wait for `backend.pid` to disappear before relaunching — Spring holds the port during context teardown

### Fallback: mise / mvn

- `mise run //:dev:server` — community edition app dev server with DevTools (foreground; redirect to `logs/server.log` at the call site); `mise run //:dev:cloud` — the cloud app (needs the gitignored dev files in `cloud/src/main/resources`)
- `mise run //backend:test` — `common`, `core` and `ce` suites on this checkout's slot DB (`PU_SLOT`); `mise run //backend:cloud:test` — `common`, `core` and `cloud`; `mise run //backend:test:all` — all five modules in one Maven run (CI uses it)
- `mise run //backend:build` (fat jar) · `//backend:build-image [--push]` (`docker buildx`, `--push` is CD path) · `//backend:seed [-- org_xxx [true]]` (dev fixtures via the Seeder admin MBean — dev server must be running; pick the tenant by Clerk org id when there are several) · `//backend:clean` (drops the dev `pumpup` DB via mongosh, clears app state, `mvn clean`)
- **Backend is a single Maven module** — `mvn ... -pl backend -am` is correct and must run **from the repo root**; from `backend/` it errors `Could not find the selected project in the reactor`

## DTOs at the IO boundary

Entities are records (see Entity pattern) but carry Mongo concerns and `ObjectId` ids — map to record DTOs at the IO boundary. Internal services pass entities directly; the DTO layer exists only at the edge.

- **DTOs are wrapper classes holding inner records** (class-as-namespace), one per surface area: `pumpup/io/rpc/dto/` has `CommonDto`, `EventsDto`, `HitlDto`, `AgentDto`, `SystemDto`; the assistant's tools have `AssistantTypes` in `pumpup/core/assistant/`. RPC codegen requires records anyway
- **One MapStruct mapper per IO surface, not per entity** — `RpcDtoMapper` (`io/rpc/dto`), `AssistantMapper` (`core/assistant`), `AppMapper` (`common/mappers`). Extend the existing one for a new mapping; we hate file sprawl
- **Partial updates** go through `pumpup.common.Records` — `update(...)` (fluent, compile-time per-field type pairing) or `applyUpdate(...)` (reflective, name-matched). Mappers stay MapStruct-pure, entity → DTO only
- **Sum-type DTOs**: a sealed interface of records marked `@RpcUnion` → TS discriminated union with a `type` discriminator (= the arm's simple name), serialized polymorphically by `RpcUnionJacksonModule`. Arms are plain records with no `type` component, always referenced via the interface
- **MapStruct + audit fields**: source paths are `_audit.createdAt` / `_audit.lastModifiedAt` — the nested `PUDocument._audit` record

## Authentication & tenancy

Design — Clerk JWT claims, hot/cold auth path, billing/RBAC → authorities, agent API keys, single-tenant model: `tech-docs/current/auth.md`.

- Gate with `@PreAuthorize` (`hasRole`/`hasAuthority`) — method security is on. `@RequiresRole(Role.ADMIN)` is the templated meta-annotation. `SpaUserPrincipal.hasFeature(...)` for inline checks
- **Single-tenant per pod:** Each pod has its own Atlas DB and GCS bucket. Domain documents carry no `tenant` field and queries run unscoped. `TenantStore` holds the singleton `Tenant` (volatile-cached in memory, refreshed on `save()`). For system/scheduled work mint `AuthUtils.getOrgSystemToken(tenant)`
- **Principal access**: `AuthUtils.getPrincipal()` (static, throws) or `CurrentUserService.getPrincipal()` (bean, `Optional`, for may-be-absent contexts like async listeners). Never hand-roll `SecurityContextHolder` + `instanceof`

## Database

MongoDB + Spring Data; Flamingock migrations in `pumpup.infra.migration` (`_NNNN__Name.java`). Design, index policy, local state layout: `tech-docs/current/backend-arch.md`.

- **Own collection vs nested**: a type you query or write on its own gets its own collection (`Form`, with `projectId`); a type wholly owned and only read or written through its parent stays nested (`Steps` in `Agent`)
- **Indexes live in Flamingock migrations, never `@Indexed`/`@CompoundIndex`** (`autoIndexCreation` is off) — add or alter in a new `_0002+` change, not by annotating and not by editing `_0001__Initial` (prod has applied it)
- **A new primitive or non-null field on an existing entity needs a backfill migration** (`_0006__ChildOutputs`, `_0012__RunAutoResume`) — old documents lack it and fail to load. Tests start from an empty DB, so they never catch it
- **A migration that reshapes data must carry the state its writers changed elsewhere.** A flag can mark a side effect done in another collection: an archived session event already released its uploads, which the sweep then deleted. `_0028__SessionText` brought archived chat messages back into the replay with their deleted `gs://` files and broke that chat (#309). Before writing one, list what the old code did when it set each flag; afterwards, query prod for references to documents that no longer exist
- **Load-or-404**: `repo.findByIdThrow(id)` — a `PUMongoRepository` default, overridden per-repo for an entity-named message. Throws `ResourceNotFoundException` → 404 on both REST (`ApiExceptionHandler`) and RPC (`rpcExceptionTranslator`). Never hand-roll `findById(...).orElseThrow(...)` at a call site
- **Multi-filter list endpoints: don't multiply derived `findByXAndY` methods** (combinatorial per filter) — compose optional filters into one `Query` in a search service (the `HitlSearchService` pattern: one `if` per filter, `MongoTemplate.find`)
- Method-based queries over `@Query` where possible. For lists/sets, one general query plus a default method passing the right status members. Projection needs no `fields` so long as the target is a record with matching names
- **Spring Data Mongo 5.x**: `IndexOperations.ensureIndex` is `@Deprecated(forRemoval = true)` — use `createIndex`. A migration `Index().on("tenant", ASC)` names the index `tenant_1` unless you `.named("tenant")`
- **`@DocumentReference` repo derivation breaks with a manual `getXId(): String` helper** — the phantom property fails the type match (symptom: `No property 'appId' found ... Did you mean: app`). Drop the helper and let MapStruct read `app.id`; `LazyLoadingProxy.getId()` is load-safe
- **Unique-index races** (find-then-save) surface as the generic `DuplicateKeyException` — map once to 409 in `ApiExceptionHandler`, don't catch per-site
- **Event writes go through `EventIngestService` — put cross-cutting validation where every relevant path passes.** It exposes `ingest` (generic events: inert `note` / `assignment` / non-transitioning `exception` / `timeout` → the non-transactional `recordSimple`; actions and transitions → the `@Transactional recordAndApply`), `openRequest` / `answerRequest` (the HITL gate ops), and `stopRun` / `resumeRun` (run lifecycle); request/response/lifecycle payloads are rejected by `ingest`'s routing switch. Every entry point retries transient Mongo transaction conflicts (Spring Framework's `core.retry`, classified on the driver's `TransientTransactionError` label — retried losers resolve via state guards as 409s). `HitlEventRecorded` publishes once per durable record from the single insert path, `RunService.recordEvent`
- **`Event` is a regular `PUDocument`** (no longer `@TimeSeries`)

### Entity pattern (records-based — standard for all new entities)

- `@Document` entities are records implementing `pumpup.domain.common.PUDocument`, embedding shared audit metadata via `@Unwrapped.Nullable PUDocMeta doc` — the BSON layout stays flat
- **`@Id` lives on the entity record, not inside `PUDocMeta`** — Spring Data does not populate a generated id into a component inside `@Unwrapped`. Symptom: insert succeeds but the returned record has a null id → NPE downstream in the mapper
- **`@Id` is null at factory time.** Spring generates it on first save and returns a new record. Pre-generating client-side (`new ObjectId()`) makes Spring's `isNew()` see a non-null id, treat the save as an update, and silently skip `@CreatedBy`/`@CreatedDate`
- **`@Indexed` is forbidden on the owning `@Unwrapped` property** (and indexes belong in Flamingock migrations, not annotations)
- **Derived repo queries don't traverse into `@Unwrapped`** — `findByProjectId` works because `id` is top-level on `Project`; a path like `findByProjectDocId` won't resolve. Use `@Query` if you must
- **Construction**: the static factory `Entity.create(...)` is the only intended path. No secondary constructors. Compact constructors are validation-only (real invariants, e.g. `RunTypes`) — no null-coercion; NullAway checks call sites at compile time
- **Nullability**: free-text strings are non-null with a `""` factory default; optional FK / reference / timestamp fields are `@Nullable T`; collections are never null (`List.of()` / `Map.of()`); id, doc, audit, and required business fields are non-null in the type — trust JSpecify and the factory, which passes `Utils.toNonNull(null)` for each such field (null until first save, entity pattern)

## Configuration

**Env vars flow through `application.yml` into typed config objects — never `@Value("${ENV_VAR}")` a raw env into a bean.** Wire the env into a property under `app.*` (e.g. `app.core.slot: ${PU_SLOT:0}`), bind it onto a `@ConfigurationProperties` record (`PUConfigProps` = `app.core`), and read the record — via `EnvService.config` for env-aware beans. Raw-env `@Value` skips typing and validation and couples the bean to the environment; reserve it for framework-standard keys. Example: `MongoClientConfig.getDatabaseName()` reads `envService.config.slot()`, not `PU_SLOT` directly.

## AI integration

Stack (Spring AI, Vertex Gemini, JTE prompt templating): `tech-docs/current/backend-arch.md`; the hosted agent turn: `tech-docs/current/hosted-agent.md`.

**Inject `ChatClient` / `GoogleGenAi*` / GCS `Storage`/`Bucket` only with `@Lazy`** — it keeps credential and client construction off the boot path. An eager injection point silently re-couples it to startup: no failure, just a slower boot. `AIConfig` is `@Lazy`, and `@Lazy` is a copyable Lombok annotation so it propagates through `@RequiredArgsConstructor`.

## RPC and codegen

Endpoints are `@RpcEndpoint`-annotated `@Service` beans implementing `RpcBean` in `pumpup.io.rpc`. The framework is jrpc (`com.pumpup:jrpc-*` from Maven Central, source [pumpupai/jrpc](https://github.com/pumpupai/jrpc)), version `jrpc.version` in `backend/pom.xml`. Spec: the [jrpc spec](https://github.com/pumpupai/jrpc/blob/main/docs/spec.md); our surface: `tech-docs/current/rpc-fe-be.md`.

- TS types + typed client are emitted by the `jrpc-codegen` APT processor into `frontend/src/rpc/generated/{types.ts, client.ts, runtime.ts}` on every `mvn compile -pl backend -am`. **Commit the generated diff alongside the backend change** so the FE builds without Maven; CI `git diff --exit-code`s it
- **IntelliJ / `build_project` runs APT incrementally** and only re-emits endpoints whose sources changed, so `client.ts` ends up holding whichever endpoints APT touched most recently and drops the rest. Symptom: the FE crashes with `Cannot read properties of undefined (reading 'info')` on `rpc.system.info.query`. Fix and prevention: always run a full `mvn compile -pl backend -am`, not just an IDE build, after a change affecting codegen
- **To try a jrpc change before it is released**: `mvn install` a `-SNAPSHOT` version in `../jrpc` and point `jrpc.version` at it
- **`/api/**` serves nothing** — chain and version machinery stay wired for the next API surface, so an unmatched `/api/...` 401s rather than 404s. The parked agent REST controllers are in `ignored/io/agent_api/`
- **Domain value types travel on the wire directly** — thin request envelopes wrap `RunTypes.*`; no 1:1 DTO mirror plus a hand-rolled mapper. **No Jackson annotations** on the domain types (one exception: `Field`'s static `@JsonTypeInfo`/`@JsonSubTypes`, which victools needs for the agent tool schema — list every new arm there): the wire is uniformly camelCase fields + UPPER_SNAKE enum `name()` (both Jackson defaults), so the *same* types serve the SPA RPC wire and the assistant tools. Spring Data Mongo persists by field name / enum `name()` independently. Conventions: `tech-docs/current/rpc-fe-be.md` (JSON wire)
- **`ObjectId` JSON binding is automatic** via the ServiceLoader-backed `ObjectIdJacksonModule` (24-char hex) — type id fields as `ObjectId`, not `String` plus a converter
- **Omitted/null JSON collections become empty** globally via `JacksonConfig` (a `JsonMapperBuilderCustomizer` config-override scoped to `List`/`Set`/`Map`/`Collection`; nullable scalars stay null) — not a per-field `@JsonSetter`, a null-coercing compact ctor, or a controller `requireNonNullElse`
- **Validation is single-sourced in domain compact constructors.** `ApiExceptionHandler` maps `HttpMessageNotReadableException` → `validation_failed` 400, so ctor invariants and bad enum tokens surface structured — don't duplicate them as DTO `@AssertTrue` (reserve that for cross-record rules with no single-type home)

## Where validation lives

Split by what the rule is about, not by where it's convenient:

- **Field and object shape** (present, non-blank, in range, parses) → the IO boundary. Jakarta annotations on the request DTO; the RPC dispatcher and Spring MVC both enforce them
- **Business and domain rules** (uniqueness, slug derivation, graph invariants, state legality) → the service or the domain type. Reach for Jakarta where it fits rather than hand-rolling a call: a compact constructor for single-field invariants, and **`@JsonIgnore @AssertTrue` on a boolean method** for cross-field ones (`Steps.isGraphValid`). A custom class-level `@Constraint` + `ConstraintValidator` buys per-rule violation messages for ~25 lines of boilerplate — not worth it unless the caller must know *which* rule broke; keep the detail in a plain method (`Steps.mkProblems`) instead
- **`ValidatingEntityCallback` is registered** (`MongoDataConfig`), so entity constraints fire on *every* `save`/`insert`, not just at the boundary — that's the backstop for seeders, tests and direct repo writes. Cascade into embedded value types with `@Valid` on the owning component
- `ConstraintViolationException` maps to a structured 400 on all three surfaces (`ApiExceptionHandler`, `GlobalExceptionHandler`, `rpcExceptionTranslator`) via `Exceptions.mkViolationMessage` — never a 500
- Rules that need a repository (does this edit strand a live run?) can't be a constraint; they stay in the service, inside the transaction

## Testing

- JUnit 5 + Spring Boot Test; ArchUnit for architecture tests
- **Run the full suite with `mise run //backend:test`** (slot-scoped DB from `PU_SLOT`). For a subset, still go through the slot task so the slot DB is kept: `mise run //backend:test -- -Dtest=ClassA,ClassB -Dsurefire.failIfNoSpecifiedTests=false` (`--` args pass through to `mvn test`). A bare `mvn -pl backend test -Dtest=…` misses `PU_SLOT` and hits slot-0 `pumpup-test`, colliding across worktrees and with a running instance
- **Integration tests need live Mongo with an `rs0` replica set** (change streams + multi-doc transactions). `BaseIntegrationTest` is `@SpringBootTest` on the `test,local` profile, **not** Testcontainers. CI starts Mongo via `supercharge/mongodb-github-action`; locally run any 8.x replica-set instance
- **Tests run migrations from scratch**: `TestConfig.mongoTemplate` drops the whole slot-scoped test DB at context start, then Flamingock runs during bean creation (`management-mode: initializing_bean`, after the DEKs), so every run recreates all indexes from `_0001__Initial`
- **Test `Clock` is fixed** at `2024-01-15T10:00:00Z` UTC. Seed time-relative data (e.g. `_id` timestamps via `new ObjectId(Date.from(...))`) off the injected `Clock`, never `Instant.now()`, or assertions skew
- **Overriding a bean: a nested `@TestConfiguration` needs an explicit `@Import`** — `@SpringBootTest(classes = Backend.class)` does not auto-detect one. Add `@Import(MyConfig.class)` with a `@Primary` bean to shadow the production `@Component`. A child `@Import` does not shadow the parent's `@Import(TestConfig.class)`; both apply
- **Embedded H2 MVStore is in-memory under test** (`MVStoreConfig` checks `envService.inTestMode()`) so each cached context gets its own lock-free store. A file-backed `.data/pumpup.mv` throws `OverlappingFileLockException` when a second context opens it in one surefire JVM, and would clash with a running dev server
- **The suite's `GcsObjectStore` is `InMemoryObjectStore`** (`TestConfig`). A test that needs the real `{projectId}-files` bucket sets `app.test.real-gcs=true` (`UploadServiceIntegrationTest`, the live tests) and best-effort deletes its blobs in teardown; the dev SA has a private key, so `signUrl` works locally and in CI. Prod caveat: the GCE runtime SA has no key, so V4 signing needs IAM `signBlob` + `roles/iam.serviceAccountTokenCreator` on the SA itself
- Live Gemini/Vertex tests are gated on `PUMPUP_AI_LIVE_TEST` and skipped in CI and the default suite: `mise run //backend:cloud:test:live` runs the agent scenarios (`*Live*Tests`, real Gemini + Brave + the local sandbox image)
- Sandbox tests (`DockerRunExecBackendTest`, the `Bash` paths in `RunAgentServiceTest`) need Docker and a locally built `pumpup-sandbox:local` (`mise run //:build-local-sandbox`) — they run unconditionally, a missing image fails them

## Common issues

- **Annotation-processor failures cascade silently**: when one APT (jrpc-codegen, Flamingock, MapStruct) errors, Lombok's round is skipped and the repo erupts with `cannot find symbol: log`. **Read the FIRST error line, not the cascade**
- **`testCompile` is all-or-nothing** — one stale test file fails the whole module's test compile, so no tests run and the suite reddens for reasons unrelated to your diff. `mvn -pl backend test-compile` lists every such error; check before blaming yourself. `build_project` also skips test compilation while *main* sources have errors, so a pre-existing test break only surfaces once main compiles
- **Spring DI cycle (`BeanCurrentlyInCreationException`)**: don't reach for `@Lazy`. Convert one direction to a Spring event — records in `pumpup.external.AppEvents` (single file, inner records), `@EventListener` on the reacting service
- **Same-simple-name beans clash** — two `@RestController`/`@Component` classes with the same class name in different packages throw `ConflictingBeanDefinitionException` at boot. Give explicit bean names (e.g. `@RestController("agentUploadController")`)
- **`AbstractMongoClientConfiguration.mongoClient()` is no longer `@Bean`** in Spring Data MongoDB 5 — override with an explicit `@Bean` if something needs a `MongoClient` visible to `@ConditionalOnBean` (e.g. `MongoHealthContributorAutoConfiguration`). See `MongoClientConfig.java`
- **JetBrains MCP `read_file` can lag behind an Edit/Write** — if a read shows pre-edit content right after a successful tool call, `git diff` is the source of truth
- **GCP auth errors**: `mise run reauth`. **Database reset**: `mise run //backend:clean`

Container packaging (`docker/app.Dockerfile`, `jlink`, Leyden AOT, CI-friendly versioning) is in `tech-docs/current/build.md`.

## References

Javadocs — [Spring Boot](https://docs.spring.io/spring-boot/api/java/index.html) · [Spring Security](https://docs.spring.io/spring-security/site/docs/current/api/index.html) · [Spring Data MongoDB](https://docs.spring.io/spring-data/mongodb/docs/current/api/index.html)

HTML docs — [Spring Boot](https://docs.spring.io/spring-boot/index.html) · [Spring Security](https://docs.spring.io/spring-security/reference/index.html) · [Spring Data MongoDB](https://docs.spring.io/spring-data/mongodb/docs/current/reference/html/)

context7 ids — Spring Boot docs `websites/spring_io_spring-boot` · Spring Security docs `websites/spring_io_spring-security_reference_7_0` · Spring Boot source `/spring-projects/spring-boot` · Spring Security source `/spring-projects/spring-security` · Spring Data MongoDB source `/spring-projects/spring-data-mongodb`

Library-specific:

- **spring-ai-agent-utils** (`WebFetch` / `WebSearch` host tools) — [docs](https://github.com/spring-ai-community/spring-ai-agent-utils/tree/main/spring-ai-agent-utils/docs) · [source](https://github.com/spring-ai-community/spring-ai-agent-utils/tree/main/spring-ai-agent-utils/src/main/java/org/springaicommunity/agent/tools). Released on Maven Central, pinned exactly in the pom
- **gatherers4j** (reusable Stream Gatherers) — <https://raw.githubusercontent.com/tginsberg/gatherers4j/refs/heads/main/README.md>
- **jbang-jash** (shelling out to subprocesses) — [README](https://raw.githubusercontent.com/jbangdev/jbang-jash/refs/heads/main/README.md) · [source](https://github.com/jbangdev/jbang-jash/tree/main/src/main/java/dev/jbang/jash)
- **throwing-function** — checked-exception-aware variants of `java.util.function`. [README](https://raw.githubusercontent.com/pivovarit/throwing-function/master/README.md) · [source](https://github.com/pivovarit/throwing-function/tree/master/src/main/java/com/pivovarit/function). Common pattern: `.map(ThrowingFunction.unchecked(Files::newInputStream))` inside an Optional/Stream chain, catch the wrapper at the boundary, rewrap as `IntegrationException`. **Naming differs between versions** — `master` says `CheckedException` in `com.pivovarit.function`; **v1.6.1 (ours)** says `WrappedException` in `com.pivovarit.function.exception`. Always read the tag matching the pom version, not `master`
- **Flamingock** — `https://docs.flamingock.io/llms.txt` is unreliable for package paths and Spring property names. For property names read `io.flamingock:flamingock-springboot-integration` → `io.flamingock.springboot.SpringbootProperties` (e.g. `management-mode`, not the docs' `runnerType`). For imports and change-class shape see the [examples repo](https://github.com/flamingock/flamingock-java-examples/tree/master/inventory-orders-service/src/main/java). Gotchas: `@TargetSystem` requires `id = "..."` (positional doesn't compile); `flamingock-mongodb-externalsystem-api` must be added to the pom explicitly (not transitive); change files must be named `_NNNN__Name.java`
