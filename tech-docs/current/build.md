# Build & Packaging

The JVM services (`backend/ce`, `backend/cloud`, and the private Control Plane) share one 2-stage Dockerfile (`docker/app.Dockerfile`, filtered by `docker/app.Dockerfile.dockerignore`) built via `docker buildx` on Alpaquita Linux `glibc` (`bellsoft/liberica-runtime-container:jdk-all-27-slim-stream-glibc` builder + `bellsoft/alpaquita-linux-base:stream-glibc` runtime):

- **Layers + custom JRE**: `java -Djarmode=tools -jar app.jar extract --layers` unpacks Spring Boot 4.2 layers copied in change-frequency order; `jdeps --multi-release 27 -R` plus 4 dynamically-loaded modules (`jdk.crypto.ec`, `jdk.charsets`, `jdk.management.agent`, `jdk.naming.dns`) feed `jlink` (the `jdk-all-27-slim` builder already includes `jmods` and `objcopy` for `--strip-debug`).
- **Leyden AOT cache**: an offline `-Dspring.context.exit=onRefresh` training run on the `aot` profile (core `application.yml` plus each build's `environments.yml`: `flamingock.enabled=false`, `app.aot-training=true` skipping CSFLE key bootstrap, unreachable local Mongo URI, GCP starters off, dummy `@Profile("aot")` `GoogleCredentials` bean) writes `/app/app.aot` inside the target-arch container (startup only — `known-issues.md`). Both training and `ENTRYPOINT` pass `--add-modules=jdk.management.agent` so K8s JMX flags in `JDK_JAVA_OPTIONS` match the AOT module graph.
- **JVM memory flags**: Passed via `JAVA_TOOL_OPTIONS` (built from `DEFAULT_JAVA_TOOL_OPTIONS`, so runtime overrides work; `ENTRYPOINT` keeps only OOM/AOT/system flags). Default (CE): `-XX:+UseSerialGC -XX:MaxRAMPercentage=60.0 -XX:MinHeapFreeRatio=20 -XX:MaxHeapFreeRatio=30` (with `-Dpu.cache.dir=/var/app/cache` in `DEFAULT_JDK_JAVA_OPTIONS`, so overriding `JAVA_TOOL_OPTIONS` in `docker-compose.yml` preserves the cache dir). Cloud tenants override `JAVA_TOOL_OPTIONS` in `fleet/` with G1GC (`MaxRAMPercentage=55.0`, `GCTimeRatio=4`, `G1PeriodicGCInterval=60000`), and Control Plane uses G1GC (`MaxRAMPercentage=65.0`, default `GCTimeRatio`, `G1PeriodicGCInterval=60000`); both set cache/JMX options in `JDK_JAVA_OPTIONS`.
- **Mise tasks & CI**: `//:build-cloud` builds the cloud app with the FE bundle as `pumpup-cloud:local` (`//:build-cloud-jar` stops at the jar; `//backend:cloud:build-image` is the image step alone). The deployed tenant image and the Control Plane image are built in the private repo. `//backend:build-image` builds `pumpup-ce:local`, or `--push-digest --platform <p>` in `release-images.yml` (native `ubuntu-24.04` + `ubuntu-24.04-arm` matrix merged with `docker buildx imagetools create` into `pumpupai/pumpup`).
- **Overrides source root**: `build-helper-maven-plugin` adds `backend/src/overrides/java` beside `src/main/java`, for upstream overrides and workarounds. Live list in its `README.md`.
- **Snapshot repository**: `backend/pom.xml` lists Maven Central's snapshot repository (snapshots only) for `mcp-client-security`, pinned to one timestamped build until a release has its fixes. Drop the repository with the pin.

## JTE templates

`jte-maven-plugin` precompiles two sets: `src/main/jte-prompts` (agent and chat prompts, `Plain`, no escaping) and `src/main/jte-web` (public HTML pages, `Html`, auto-escaped, typed `WebTemplates`). There is no Spring starter and no hot reload: `mise run //backend:templates` recompiles and restarts the dev server. The public pages' own CSS is `resources/public-web/`, served at `/public/assets/**`.

## Sandbox image

`docker/sandbox/Dockerfile` + `mise run //:build-local-sandbox`: host arch tag `pumpup-sandbox:local` (the x86-64-v3 base can't run under Rosetta). Contents and pins: `hosted-agent.md`. CI builds it on every backend test run (`docker/build-push-action`, `load` as `pumpup-sandbox:local`) with a buildx `type=gha` layer cache, so an unchanged Dockerfile is a cache restore.

## Versioning

- **Maven CI-friendly versions**: backend pom is `<version>${revision}</version>` with a
  `<revision>` property; bump-my-version targets the property (`.bumpversion.toml`). No `flatten-maven-plugin` — we don't publish artifacts.
- **The semver major is load-bearing as the API version**: the `ApiVersion` bean reads it from
  `build-info.properties` (spring-boot `build-info` goal) and travels as the `X-API-Version` header
  on `/api/**` — a major bump IS an API-contract bump. Bump major only with that intent. Dormant
  while `/api/**` has no endpoints.

## Local worktree slots

`mise.toml` reads the required worktree-local Git config `pumpup.slot`; ports and Mongo database
names derive from it, independently of the checked-out branch. Fixed interactive worktrees are
assigned explicit slots (`main` = 0, `dev-2` = 2, `dev-3` = 3). Agent worktrees allocate 20–50
through `scripts/worktree-slot.py create` and release them with `teardown`; the file-locked
slot registry is the gitignored `.worktree-slots.json` in the source checkout. `mise run
//:worktree:setup` / `//:worktree:teardown` wrap the toolchain half of the bootstrap — slot
allocation can't run through mise, which needs the slot to resolve its own env.

## CI

`test-backend.yml` starts an rs0 Mongo replica set, writes the `TEST_GCP_CREDENTIALS` and `TEST_LOCAL_ENV` secrets to the ignored dev files, then runs `//backend:test:all` (all five modules in one Maven run). A pull request from a fork gets no secrets and runs `//backend:test`. It runs when `backend/**`, `docker/sandbox/**`, `pylib/**`, the root `mise.toml` or the CI files change.

The workflow also fails when the generated RPC stubs differ from the committed files.

`test-frontend.yml` runs `//frontend:test` (Vitest) when `frontend/**`, the root `mise.toml` or the CI files change, with a JUnit report. `lint.yml` runs on every push and pull request. No check is required by the `main` ruleset: the person who merges reads them.

Workflows: `lint.yml`, `test-backend.yml`, `test-frontend.yml` and `release-images.yml`. The deploy workflow is in the private repo.

A release is one commit that sets the version in `VERSION`, `backend/pom.xml` and `frontend/package.json`, with the tag `v<semver>`. The tag starts `release-images.yml`, which pushes the images to Docker Hub and attaches `pumpup-docker.tar.gz`, `install.sh` and `checksums.txt` to a draft GitHub Release. The GitHub Release is published once the images are up (by `/deploy` or by hand).

## Static analysis & formatting

Backend only. jrpc lives in its own repo with its own lint setup.

### Error Prone + NullAway (the null gate)

- Wired in `backend/pom.xml`: `error_prone_core` 2.49.0 + `nullaway` 0.13.5 appended **last** in
  `<annotationProcessorPaths>` (must register after Lombok/MapStruct/jrpc-codegen/flamingock).
- Args live in the shared plugin `<compilerArgs>` — identical for main and test compiles on
  purpose: a per-execution override makes IDEA split the module into `backend.main`/`backend.test`,
  losing IDE module config (`ignored/` exclusion, run configs). **Test sources are opted out via
  `-XepExcludedPaths:.*/src/test/.*`** instead (they aren't `@NullMarked`).
- IDEA imports the args and runs EP+NullAway in its own build too (JPS's stock jdk.compiler
  opens suffice) — IDE builds show the same warnings/errors as `mvn compile`.
- **Severity contract: `-Xep:NullAway:ERROR` is the only hard gate.** Other EP checks stay at
  default severities (warnings; `failOnWarning` stays false). `mvn compile` failing = a real
  null bug.
- NullAway opts: `JSpecifyMode`, `AnnotatedPackages=pumpup,com.pumpup` (so the `@NullMarked`
  jrpc-api jar counts as annotated at backend call sites), `TreatGeneratedAsUnannotated`,
  `CheckOptionalEmptiness`, `AcknowledgeRestrictiveAnnotations`.
- `-Xep:UnusedVariable:OFF` — its suggested-fix generation crashes on fields only Lombok's
  generated ctor uses; IntelliJ covers unused symbols.
- EP needs jdk.compiler add-exports/add-opens: in `.mvn/jvm.config` **both** at root and
  `backend/` — Maven reads jvm.config from the *invocation* dir, and we invoke from both.
- Sanctioned suppressions: `Utils.toNonNull(null)` per argument in entity factories (id/audit
  null until first save — the entity pattern) and `@SuppressWarnings("NullAway.Init")` on
  set-once-at-boot static bridges (`IOHelper`).

### Formatter (jbang-fmt on commit)

- hk.pkl step `jbang-fmt` (pre-commit fix + CI `hk check`), glob `backend/**/*.java`:
  `jbang jbang-fmt@jbangdev --style quarkus --indent-with space --indent-size 2
  --line-length 120`. Eclipse JDT underneath — **leaves comments and imports alone** (why
  google-java-format was rejected: it reflows `///` javadoc and strips/strict-orders imports).
- Caveats: the catalog ref `jbang-fmt@jbangdev` is unpinned (no version lock); hk check/fix
  auto-stages the files it touches — `git reset` after if you want the diff unstaged.

### ArchUnit

- `backend/src/test/java/pumpup/ArchitectureTest.java` (runs in the normal suite): layering is
  io → core → domain; rules are domain ↛ {core, io} and core ↛ io. domain → infra is allowed.

### Compact-ctor policy

- **Validation-only.** Compact ctors express real invariants (`RunTypes` Attachment /
  Outcome / Field). The Mongo-default null-coercion ctors are gone — NullAway guards call
  sites; pre-existing docs missing a field now hydrate `null` uncorrected (accepted dev-stage
  risk, wipe if it bites).

### SpotBugs — skipped

Analyses bytecode and (as of 4.9.x) predates JDK 26 — can't read preview class files; Error
Prone covers the space at source level. Revisit if a JDK-26-compatible release lands.
