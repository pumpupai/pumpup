# Admin over JMX

Our minimal admin surface: operator verbs as JMX MBeans, driven by JConsole live and `jmxterm` scripted.
Not Actuator `@Endpoint` — nothing here wants HTTP, auth or versioning.

## Writing one

`@Component` + `@ManagedResource(objectName = "pumpup:type=Admin,name=<Name>")`, `@ManagedOperation` per
verb, return a `String` for the operator. Example: `pumpup.io.tasks.DevSeeder`. Add each new operation to the table below.

JMX threads carry no `SecurityContext` — tenant-scoped work must set a principal and clear it in a
`finally` (`DevSeeder.runSeed`). `spring.jmx.enabled` exports; tests disable it.

## Operations

All in `pumpup.io.tasks`. The bean is `pumpup:type=Admin,name=<Bean>`.

| Bean | Operation | What it does |
|---|---|---|
| `Seeder` (`DevSeeder`) | `runSeed <clerk org id or ""> <force>` | Seeds fixture agents, runs and events into one local tenant (`//backend:seed`) |
| `Tasks` | `sweepWorkspaces` | Sweeps the workspace and scratch dirs of gone or long-finished runs now |
| `Tasks` | `refreshAllSummaries` | Writes every project's stale Playbook summaries now, tenant by tenant (`assistant.md`) |

One operation:

```
echo 'run -b pumpup:type=Admin,name=Tasks refreshAllSummaries' | jbang org.cyclopsgroup:jmxterm:1.0.4:uber -n -v silent -l localhost:$PU_JMX_PORT
```

## Reaching it

**Local** — `//:dev:server`, `//:dev:cloud` and `//backend:cloud:run` pass `-Pdev-server`, a pom profile adding the remote-JMX flags on
`$PU_JMX_PORT` (`9020 + PU_SLOT`), loopback, no auth or TLS. Opt-in, so a bare `mvn spring-boot:run` and the IDE
config are untouched. It can't be `JDK_JAVA_OPTIONS` locally: every JVM picks that up and `spring-boot:run` is
two, so the second fails to bind.

Scripted shape, from `//backend:seed`:

```
echo 'run -b pumpup:type=Admin,name=Seeder runSeed "<clerk org id or blank>" <force>' | jbang org.cyclopsgroup:jmxterm:1.0.4:uber -n -v silent -l localhost:$PU_JMX_PORT
```

jmxterm reads stdin only, hence the pipe; it splits params on whitespace, also inside quotes, so escape a space with a
backslash (`setAuthorName <id> Pump\ Up`) and address a tenant by Clerk org id, never by name (`mise run //backend:seed -- org_xxx`; blank = the only tenant; `-- org_xxx true` deletes and re-creates
existing seed agents); its attach-by-PID path is JPMS-blocked on JDK 26 (reflects into
`jdk.jconsole`), hence the port. JConsole is unaffected.
