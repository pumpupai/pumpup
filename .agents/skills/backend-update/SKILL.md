---
name: backend-update
description: Bump backend Maven dependencies to their latest stable releases from `mise run //backend:outdated`, fix the enforcer version pins the bumps disturb, and verify main + test sources compile. Use when asked to update, upgrade, or refresh backend dependencies.
argument-hint: [--allow-boot]
---

# Backend dependency update

Working file: `backend/pom.xml`. Never commit.

## 1. Collect

Run `mise run //backend:outdated` from the repo root and read the whole report (Dependencies, Dependency Management, pluginManagement).

## 2. Triage each line

- **Skip pre-releases**: `-M1`, `-RC`, `.Beta`, `-beta`, `-alpha`. If the only newer version is a pre-release, the artifact stays.
- **Skip Spring Boot** (`spring-boot-*`, `spring-security-*`, the parent) unless `$1` is `--allow-boot`.
- **Boot-managed transitives** (no `<version>` in our pom: h2, mongodb-crypt, junit-platform-launcher, micrometer-*) follow the Boot BOM. Do not add a version; report them.
- **BOM-managed** (GCP starters, guava, flamingock-*, spring-ai-*): bump the BOM import, not the members. If a member still resolves old after the BOM bump, report it; do not pin over the BOM.
- **Everything else with a literal `<version>` or `<x.version>` property**: bump. This includes `<dependencyManagement>` pins and `<annotationProcessorPaths>` entries, which `outdated` does not scan — align `flamingock-processor` with `flamingock-bom`, `mapstruct-processor` with `mapstruct`, etc.
- A **major** jump is applied only after warning the user in the report; if the build breaks on it, revert that one and say so.

## 3. Edit

One batched edit to the pom. Update a comment whenever the bump makes it wrong (e.g. `clerk 6.0.0 declares…`).

## 4. Build

```
mise run //backend:build
mise exec -- mvn -pl backend -am test-compile
```

Both must print `BUILD SUCCESS`. `//backend:build` skips test sources, so the second command is required.

## 5. Enforcer pins

`requireUpperBoundDeps` failures print `Require upper bound dependencies error for <g:a>:<v>` followed by every path. For each:

- **Sibling drift** (e.g. bcpkix bumped, bcprov/bcutil still old): pin the siblings to the same version in `<dependencyManagement>`, via one shared property.
- **Boot-managed transitive declared higher by a bumped dep** (e.g. commons-logging, commons-codec): override Boot's `<x.version>` property in `<properties>` with a one-line comment naming who declares it. Existing examples: `commons-codec.version`, `commons-logging.version`.
- **Bumped dep drags a Jackson / Spring line above Boot's**: hold that dep at its previous version and comment why. Never override `jackson-bom.version` or Spring versions to satisfy a small library.

Re-run step 4 until clean. Each pin gets a 1–2 line comment in the existing style: who declares the lower reference, who the higher.

## 6. Overrides

`backend/src/overrides/java/README.md` lists every upstream override and workaround. For each row whose artifact was bumped, check its upstream issue or PR against the new version: if the release has the fix, delete the file (or the inline workaround) and its row. A shadow still needed is re-copied from the new version's tag with the `PUMPUP` edit re-applied, and its header and `*ShadowTest` version bumped. Run the `*ShadowTest`s, then re-run step 4.

## 7. Report

Max 5 lines unless asked: bumped (name + new version), pins added/changed, held back with the reason, BOM/Boot-managed left as-is, any major jumps, patches deleted or re-copied. Note that IntelliJ may rewrite `.idea/compiler.xml` on a pom change; leave it.
