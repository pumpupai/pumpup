# Secrets

Organization API keys for the hosted agent's sandbox scripts ([#188](https://github.com/pumpupai/monorepo/issues/188)). v1: every secret of the organization is an environment variable in every Bash call of every run, and tool results are scrubbed. The v2 egress proxy (the value never enters the sandbox) is not built. Code: `domain.integration.Secret`, `core.integration.SecretService`, `core.agent.tools.SecretScrubber`.

## Model

`Secret` (tenant-scoped `PUDocument`): `name` (`^[A-Z][A-Z0-9_]*$`, unique per tenant — index `tenant_name_idx`, `_0003__Integrations`), `value` (8–4096 chars, CSFLE random, key `auth_token_key` as `Grant.accessToken`), `updatedBy`. Only `value` is encrypted. No surface returns it.

`SecretService`: `list`, `create` (duplicate name → 409; rotate instead), `rotate`, `delete`, `loadEnv` (name → value, for the agent). No agent binding and no per-run scope.

## Surfaces

- **SPA** — `/settings/secrets` (`SecretsScreen` + `SecretsViewModel`): name, who set it, when. Any member lists; admins add, rotate, delete. The value field is single-line (`PasswordInput`).
- **RPC** — `secrets.*` (`rpc-fe-be.md`).

## Agent

`RunAgentService.turn` calls `loadEnv()` once per turn, so an add, rotate or delete applies from the next turn. The map starts with the bound Slack connection's token as `SLACKCLI_TOKEN` (`mcp-client.md`); an org secret of that name replaces it (a customer's own Slack app, without the Marketplace cap).

- **Injection** — `DockerRunExecBackend` adds the map to the env of each throwaway container, over the agent's `env` metadata of the same name (`hosted-agent.md`); a name the image itself sets is dropped. Nothing is written to the image, the workspace or the scratch dir.
- **Prompt** — `system.jte` lists the names under "Secrets" (after "Connected tools", only when there are any) with the rule: use by name, never print or store.
- **Redaction** — `SecretScrubber` replaces each value with `[secret:NAME]` in the result of every workspace tool (`WorkspaceWrappedToolCallback`: Bash, Read, Write, Edit, Grep, Glob, ListDirectory), before the model, the session transcript and the PostHog span see it. Matched forms of the whole value: raw, JSON-escaped (a tool result is JSON-quoted text), URL-encoded (form and percent encoding), hex (both cases), base64 (standard and URL-safe, with and without padding) of the value and of the value plus a newline (`echo $NAME | base64`). Longest first.

Observed with Gemini, not enforced: a secret named in the agent instructions is used; the same request in the run's own text (seen when that was the `run_instructions` key; now the input text) is refused as an injection and reported with `reportException`.
