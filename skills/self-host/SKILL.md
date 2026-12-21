---
name: self-host
description: Set up, configure, and verify a Pump Up Open Source deployment with Docker Compose. Use when installing Pump Up locally or on a server, configuring BYO-LLM providers, wiring OIDC (Dex, Keycloak, or an external IdP), or troubleshooting the Compose stack.
---

# Pump Up Open Source Setup Skill

Guide the user through standing up Pump Up Open Source from `docker/`.

## 1. Check Prerequisites
- Verify Docker Engine / Docker Desktop and Compose v2 are running: `docker info && docker compose version`.
- Ask the user for:
  1. **Deployment mode**: local demo (bundled Dex) vs. enterprise demo (Keycloak overlay) vs. external OIDC IdP (Okta, Authentik, Entra ID, existing Keycloak).
  2. **LLM provider & model**: OpenAI, DeepSeek, OpenRouter, Google Gemini Developer API, or local Ollama. (Do not ask them to paste API keys into chat if they prefer editing `docker/pumpup.yaml` or using env vars directly.)
  3. **Public URL**: `http://localhost:8080` for local, or their `https://` reverse-proxy domain for production.

## 2. Build Local Images (from Source)
If pre-built images are not pulled from a registry, build them from the repo root:
```bash
mise run //:build
mise run //:build-local-sandbox
```

## 3. Create `docker/pumpup.yaml`
Copy `docker/pumpup.example.yaml` to `docker/pumpup.yaml` (gitignored) and configure:
- **LLM (`app.llm.*`)**:
  - OpenAI Responses API (`provider: openai`, default): OpenAI, DeepSeek, or OpenRouter — set `base-url`, `model`, and `api-key`.
  - OpenAI Chat Completions fallback (`provider: openai-chat`): Ollama, vLLM, or legacy compatible servers (leave `api-key` blank for local Ollama at `http://host.docker.internal:11434/v1`).
  - Google Gemini Developer API (`provider: gemini`): set `api-key` and `model` (e.g. `gemini-2.5-flash`).
- **MongoDB CSFLE key (`app.third-party.mongo.local-encryption-key`)**:
  - For anything beyond a throwaway local demo, generate a fresh 96-byte base64 key:
    `openssl rand -base64 96 | tr -d '\n'`
  - Remind the user to back up this key separately from MongoDB backups.
- **OIDC (`app.oss.oidc.*`)**:
  - Local Dex default: keep `issuer: http://localhost:5556/dex` and `jwk-set-uri: http://dex:5556/dex/keys`.
  - Keycloak overlay: leave `pumpup.yaml` untouched; `docker/keycloak/keycloak-oidc.yaml` overrides `issuer` and `jwk-set-uri`.
  - External IdP: set `issuer`, `client-id`, `scopes`, and `admin-emails`, and remove `jwk-set-uri` unless backend-to-IdP networking differs from the browser issuer URL. Configure the IdP client as a public PKCE SPA client with redirect URI `<origin>/auth/callback`.
- **Optional integrations**: `spring.mail.*` + `app.oss.notifications.mail-from` (SMTP), `app.oss.notifications.slack-webhook-url`, `app.agent.brave-api-key` (WebSearch), `app.third-party.turnstile.*`, and `app.core.allowed-private-hosts` (internal MCP servers).

## 4. Start the Stack
Run from `docker/`:
- **Default (Dex)**:
  ```bash
  docker compose up -d --wait
  ```
- **Keycloak overlay**:
  ```bash
  docker compose -f docker-compose.yml -f docker-compose.keycloak.yml up -d --wait
  ```

## 5. Verify Health & Access
1. `curl -sf http://localhost:8080/actuator/health` → `{"status":"UP",...}`.
2. `curl -sf http://localhost:8080/public/config.json` → `target: "oss"` with the expected OIDC `authority` and `clientId`.
3. Open `http://localhost:8080` and sign in (`admin@pumpup.local` / `password` for Dex or Keycloak demos).

## 6. Production Reminders
- Terminate HTTPS via the bundled Caddy overlay (`PUMPUP_DOMAIN=pumpup.example.com docker compose -f docker-compose.yml -f docker-compose.caddy.yml up -d`) for single-VPS setups, or place an existing LB (ALB/GLB/Cloudflare Tunnel/Nginx/Traefik) in front of `:8080` with `3600s` read timeout / buffering disabled for `/rpc/*` SSE streams. Update `app.core.app-domains` and `app.core.backend-domain` to your `https://` origin.
- Drop `user: "0:0"` in `docker/docker-compose.yml` to `user: "1000:1000"` + `group_add: ["${DOCKER_GID}"]` with `1000:1000`-owned data/upload/cache directories.
- On cloud VMs, block sandbox egress to `169.254.169.254` and private VPC ranges at the cloud/host firewall, and optionally enable gVisor (`app.agent.sandbox.runtime: runsc`).
