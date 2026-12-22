---
name: self-host
description: Set up, configure, upgrade, and verify a Pump Up Community Edition deployment with Docker Compose. Use when installing Pump Up locally or on a server, configuring BYO-LLM providers, managing users in users.yaml, adding HTTPS with Caddy, or troubleshooting the Compose stack.
---

# Pump Up Community Edition Setup Skill

Guide the user through standing up or upgrading Pump Up Community Edition with Docker Compose.

## 1. Check Prerequisites
- Verify Docker Engine / Docker Desktop and Compose v2 are running: `docker info && docker compose version`.
- Verify `curl` and `openssl` are installed.
- Ask the user for:
  1. **Install directory**: default `./pumpup` (or use `./docker` if they are already in a source checkout).
  2. **LLM provider & model**: OpenAI, DeepSeek, OpenRouter, Google Gemini Developer API, or local Ollama. (Do not ask them to paste API keys into chat if they prefer editing `pumpup.yaml` or using env vars directly.)
  3. **Public URL**: `http://localhost:8080` for local, or their `https://` domain for production.

## 2. Download the Docker Bundle
Unless working from a cloned repo's `docker/` directory, run the release installer (no `git` required):
```bash
curl -fsSL https://github.com/pumpupai/pumpup/releases/latest/download/install.sh | PUMPUP_DIR=./pumpup bash
```
For users who prefer not to pipe to bash:
```bash
mkdir -p ./pumpup && cd ./pumpup
curl -fsSL https://github.com/pumpupai/pumpup/releases/latest/download/pumpup-docker.tar.gz | tar xz
cp pumpup.example.yaml pumpup.yaml
```

## 3. Configure `pumpup.yaml` and `users.yaml`
In `pumpup.yaml`:
- **LLM (`app.llm.*`)**:
  - OpenAI Responses API (`provider: openai`, default): OpenAI, DeepSeek, or OpenRouter — set `base-url`, `model`, and `api-key`.
  - OpenAI Chat Completions fallback (`provider: openai-chat`): Ollama, vLLM, or legacy compatible servers (leave `api-key` blank for local Ollama at `http://host.docker.internal:11434/v1`).
  - Google Gemini Developer API (`provider: gemini`): set `api-key` and `model` (e.g. `gemini-2.5-flash`).
- **MongoDB CSFLE key (`app.third-party.mongo.local-encryption-key`)**:
  - `install.sh` generates a fresh 96-byte base64 key on first install. If the tarball was extracted manually, verify the key is not the `AAA...` placeholder and generate one with `openssl rand -base64 96 | tr -d '\n'`.
  - Remind the user to back up this key separately from MongoDB backups.
- **Public URL (`app.core.app-domains`, `app.core.backend-domain`)**:
  - Keep `http://localhost:8080` for local use, or update both to `https://<domain>` for production.
- **Auth (`app.ce.auth.*`)**: configure `app.ce.auth.org-name` and `app.ce.auth.token-ttl` as needed.
- **Optional integrations**: `spring.mail.*` + `app.ce.notifications.mail-from` (SMTP), `app.ce.notifications.slack-webhook-url`, `app.agent.brave-api-key` (WebSearch), `app.third-party.turnstile.*`, `app.core.allowed-private-hosts` (internal MCP servers), and `app.ce.telemetry.enabled: false` to opt out of the daily anonymous heartbeat.

In `users.yaml`:
- Each entry has `email`, optional `name`, `role` (`ADMIN` or `MEMBER`), and a single-quoted bcrypt `password` hash. At least one user must have `role: ADMIN`.
- Before exposing Pump Up outside localhost, replace the demo `admin@pumpup.local` password hash using:
  `docker run --rm -it caddy:2-alpine caddy hash-password`

## 4. Start the Stack
From the install directory:
- **Local or behind an existing LB**:
  ```bash
  docker compose up -d --wait
  ```
- **Single VPS with automatic Let's Encrypt HTTPS (Caddy overlay)**:
  ```bash
  PUMPUP_DOMAIN=pumpup.example.com docker compose -f docker-compose.yml -f docker-compose.caddy.yml up -d --wait
  ```

## 5. Verify Health & Access
1. `curl -sf http://localhost:8080/actuator/health` → `{"status":"UP",...}`.
2. `curl -sf http://localhost:8080/public/config.json` → `{"target":"ce","features":{"billing":false,"notifications":false,"push":false}}`.
3. Open `http://localhost:8080` (or the configured `https://` domain) and sign in.

## 6. Production Hardening & Upgrades
- **Existing LB**: keep proxy read timeouts at `3600s` (or disable buffering) for SSE streams on `/rpc/*`.
- **Drop root**: on Linux, create `1000:1000`-owned host directories for `/var/app/{uploads,data,cache}` and `/tmp/pumpup-{work,scratch}` and replace `user: "0:0"` in `docker-compose.yml` with `user: "1000:1000"` and `group_add: ["${DOCKER_GID}"]`.
- **Sandbox isolation**: block Docker bridge egress to `169.254.169.254` and private VPC ranges, set `"icc": false` in `/etc/docker/daemon.json`, and optionally install gVisor (`app.agent.sandbox.runtime: runsc`).
- **Upgrades**:
  ```bash
  docker compose pull && docker pull pumpupai/pumpup-sandbox:latest && docker compose up -d
  ```
  Re-run `install.sh` with `PUMPUP_DIR=.` whenever a release changes `docker-compose.yml` or Caddy config (preserves `pumpup.yaml` and `users.yaml`).
