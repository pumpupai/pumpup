---
trigger: glob
globs: "backend/**/*.java, **/pom.xml"
description: "Java coding style and house conventions for backend and Maven POM files."
---

# Java style

House picks — the forks where a competent Java dev could reasonably go either way and we've chosen. For anything not listed, match the surrounding file.

**`--enable-preview` is on** (compiler, surefire, boot run) — use JDK 27 preview features freely: primitive patterns in `switch` (a `boolean` selector is fine), etc.

## Formatting

- 2-space indent, 120 cols — machine-enforced on `backend/` by jbang-fmt (quarkus style) via the `hk` pre-commit step
- **Bind non-trivial helper calls to a local, never nest them in another call's arguments** — `var app = findApp(name); service.doThing(app);`, never `service.doThing(findApp(name))`. A one-token accessor chain on a load (`currentTenantBilling().stripeCustomerId()`) stays inline, and so does a small single-use mapper in a loop body or a stream lambda (`groups.getLast().add(mkTrimmedEvent(event))`)
- Import rather than FQN unless a name clash forces it
- `.formatted()` for interpolation, never `+` concatenation
- Accessibility: package-private by default, public only when crossed by beans in another package, private when it should never be exposed

## Comments

- `///` markdown javadoc, **1–2 lines max** — if it won't fit, refactor the code
- **The 1–2 lines is a shape constraint, never a licence to drop meaning.** Surplus that is implementation detail moves to a `//` body line; surplus that is contract means the method does too much — split it. Deleting semantic content to make a doc fit is the failure, not the fix
- **Every method gets one, including private ones** — unless the signature already says everything: a field-returning accessor, a trivial `@Override` yielding a constant, a one-line delegation. If the doc would restate the method name, omit it. A getter that computes, validates, or carries a precondition still gets one
- WHY, not WHAT; per-branch comments only when non-obvious
- **Javadoc states purpose/contract; implementation intent lives in inline `//` comments in the body.** A javadoc that narrates the mechanics is wrong twice — it hides the contract and starves the body of comments
- **A multi-part method body gets one short `//` line per section** (see `DockerRunExecBackend.mkCreateCmd`, `RunAgentService.mkWorkspaceTools`)
- Record components documented as `@param name …` in the class-level block

## Control flow

- Guarded `switch` over if-else chains — including a `case null ->` arm to compute a value, rather than a null ternary
- **Branching on an enum or sealed type is a switch** — even to yield a boolean (`finished()`) or to pick throw-vs-proceed (`resumeRun`); exhaustive arms, no `default`, on a small type (`Run.Status`). On a large ADT (`Payload`, 11 arms) a switch that picks a few arms keeps its `default`. Readability wins over minimality
- **A test for one arm of a sealed type is an `instanceof` pattern, deconstructing if needed** — `if (!(c.auth() instanceof StaticHeader)) throw …`, `if (x instanceof OAuth(var r, _))`. Not a switch with empty or throwing arms for the rest
- **A boolean pick is a judgement call.** Two short expressions on one line, a call or `null` included: a ternary. Arms that span lines, carry a comment, or are statements: a `switch` on the boolean. Never a nested or multi-line ternary
- **Deconstruct nested records in the pattern — don't bind-then-dereference.** `case Outer(_, Inner(String s, var _), _)` destructures *and* narrows in one step. A nested record pattern, or a type pattern narrower than the component's declared type, won't match null; a type pattern of the component's own type does, so it still needs the `!= null` guard. `_` for components you ignore
- `if (f(x) instanceof T y)` to extract and null-check in one line
- Primitive/boolean patterns are on (JEP 532 preview) — `switch (flag) { case true -> …; case false -> … }`

## Null & Optional

- **Per-package `@NullMarked package-info.java`** — the backend has no `module-info.java` (a sealed `interface` can't `permits` across packages in the unnamed module), so add one for every new package
- JSpecify placement on qualified types puts the annotation inside the qualifier: `Outer.@Nullable Inner`, `org.bson.@Nullable Document`
- `Optional` for return values, `@Nullable` for parameters. Never Lombok's nullable annotations
- **Computing a value → stay functional**: `Optional.of(x).filter(p)` over a ternary, `.orElseThrow(...)` to demand it
- **Rejecting bad input → plain `if (cond) throw`.** Don't force an assertion through `Optional.filter`
- `Utils.mapIfNonNull` / `mapIfNonNullDefault` (`pumpup.common.Utils`) for null-safe mapping

## Types

- **Class-as-namespace over file sprawl** — many small related records/enums in one wrapper (`AuthTypes` holds `Role`/`Plan`/`Feature`; `RunTypes` holds the run value types). Import nested: `AuthTypes.Plan`
- Sealed interfaces of records for sum types; exhaustive switch at the use site, not helper methods on the type
- **The exception: one method that switches on the same type more than once to change its behaviour.** Put that behaviour on the type as methods (constant-specific enum bodies, `AttachArea`) and dispatch; several switches in one method are worse than polymorphic dispatch
- Static factories for default/sentinel states over a positional `new` full of nulls
- `Req` / `Resp` postfix on types that only ever appear in a service contract
- Smart constructors over builders — a builder can't catch a missing parameter at compile time

## Naming & layout

- **`mk` constructs a value of a type** (a factory or a mapper) — it is not a synonym for "does something". A method that runs an algorithm over data takes a real verb or `calc`; a filtered view can be a noun phrase (`filesWithoutLabels`)
- **Verb-first method names** — `mk` for pure builders/mappers, `do` for effects that have no verb of their own (`doFileChanges`; but `deleteFile`, never `doDeleteFile`). Never `run` as the verb — a run is a domain entity. Never a bare noun (`recipients`, `trigger`)
- **Method order follows call flow, not visibility** — a single-use private helper sits directly after its caller, not in a trailing privates block
- **Group methods by concern, never by annotation kind** — a class with two jobs (a registry and its event listeners) keeps each job's methods together under a `/* … */` banner
- Inline trivial single-use logic; when a helper genuinely earns its place, put it right after the caller
- `Utils.idemKey(kind, id)` for system-minted idempotency keys — never hand-format. `mkV7UUID()` only when there's no natural id
- `ObjectId.toString()` IS `toHexString()` — pass ids straight into `.formatted()` / log params
- Encapsulate entity null checks as named predicates (`agent.hasActiveRuns()`)
- Log at meaningful lifecycle boundaries only — not every helper

## Modern-API picks

- **Never hand-roll PEM/key parsing** — `PEMDecoder.of().decode(pem, PrivateKey.class)` (JEP 538 preview). It infers the algorithm from the DER; the `Base64` + `PKCS8EncodedKeySpec` + `KeyFactory` route hardcodes it
- `LazyConstant` (`java.lang`, JEP 531 preview — renamed from `StableValue`) for set-once fields. Supplier-only: `LazyConstant.of(supplier)`, no external `set()`. Trigger `.get()` in `@PostConstruct` when a bean must be ready at boot rather than at first read
- **New `MongoTemplate` queries and updates name fields by method reference, not by string** — `where(PropertyPath.of(Run::status))`, `PropertyPath.of(Agent::schedule).then(Schedule::nextFireAt)`, `TypedPropertyPath.ofMany(...)` through a list; pass the entity class so `id` maps to `_id`. Existing string sites stay as they are. Migrations keep strings: they name fields of old shapes
- `import module java.base` in every file rather than individual stdlib imports

## Lombok

`backend/lombok.config` enforces the allow-list at compile time — `@Log`, `@RequiredArgsConstructor`, `@Getter`, `@Setter`, `@With`, `@SneakyThrows`; everything else errors. Records cover `@Data`/`@Value`/`@EqualsAndHashCode`/`@AllArgsConstructor`; use a manual `private Foo() {}` for utility classes and `final var` over `lombok.val`. `@SneakyThrows` is fine — prefer wrapping into `IntegrationException` at a boundary when the call site benefits from a typed exception.

# Build notes

- **`mvn test -q` swallows the summary** — pipe it: `2>&1 | grep -E "Tests run|BUILD"`
- **Enforcer `RequireUpperBoundDeps` is active** — `mvn validate` after dep changes
- **After deleting source files**: `mvn clean compile` — a stale `.class` in `target/` causes `NoClassDefFoundError`
- **After modifying the `common` API**: `mvn clean install -DskipTests` before testing dependent modules — the test classpath otherwise picks up a stale m2 jar (confusing `NoSuchMethodError` at runtime)
- POM properties own the Java version + preview flags — don't duplicate `--enable-preview` in `<compilerArgs>` or child poms
- Child poms inherit compiler config from the parent `<pluginManagement>` — override only for module-specific `<annotationProcessorPaths>`
- Internal module deps use `<version>${project.version}</version>` directly — no `<dependencyManagement>` for reactor modules
