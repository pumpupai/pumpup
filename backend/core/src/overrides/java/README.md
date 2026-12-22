# Overrides

Our overrides of, and workarounds for, upstream library code, kept apart from our own code. This folder compiles with `src/main/java` (`build-helper-maven-plugin` in `backend/pom.xml`). Each file keeps its real package, so moving a file in or out needs no import change.

## Kinds

- **Subclass**: extends an upstream class through its public API, in our package.
- **Shadow**: a copy of an upstream class, in its package and under its name, so it replaces the jar's class. Copy from the exact released version, apply only the PR's change marked `PUMPUP`, head the file with `// PUMPUP: shadows <artifact> <version> … see <PR>`, and add a version-pin test in `src/test` (`ClientRegistrationsShadowTest`).
- **Package access**: our class in an upstream package, to reach package-private members.

A dependency bump (`/backend-update`) checks every row: delete the file and its row once the release has the fix.

## Files

| File | Kind | Upstream | Remove when |
| --- | --- | --- | --- |
| `org/springframework/security/oauth2/client/registration/ClientRegistrations.java` | Shadow (spring-security 7.2.1) | spring-projects/spring-security#20022 | The fix is released |
| `pumpup/infra/ai/PUGoogleGenAiChatModel.java` | Subclass | spring-projects/spring-ai#7459 | Upstream keeps `finishMessage` |
| `pumpup/infra/ai/GeminiSafeToolCallback.java` | Subclass | spring-projects/spring-ai#7071 | Upstream sends `parametersJsonSchema` |
| `pumpup/infra/auth/oauth2client/LenientMcpMetadataDiscoveryService.java` | Subclass | spring-ai-community/mcp-security#105 | Upstream adds a 2025-03 no-metadata fallback (prefix check now uses #156's `ProtectedResourceValidator`) |

## Workarounds inside our own code

These are part of real classes, so they stay in `src/main/java`.

| Where | Upstream | Remove when |
| --- | --- | --- |
| `ToolLimitAdvisor`: matches Spring AI's breach text | spring-projects/spring-ai#7458 | A breach handler ships |
| `McpToolSearchAdvisor`: English analyzer for the tool index | spring-projects/spring-ai#7048 (PR #7457) | `LuceneToolIndex` takes an analyzer |
| `McpClientOAuthConfig`: `resource` sent on token refresh | spring-ai-community/mcp-security#124 | The fix is released |
