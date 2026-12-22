# Running Pump Up Community Edition

Pump Up Community Edition is licensed under the [Business Source License 1.1](../LICENSE). It ships as a single Docker Compose stack: the Pump Up server (with the SPA baked in) and MongoDB 8 (`rs0`).

## 2-Minute Quickstart

### Prerequisites
- Docker Engine / Docker Desktop with Compose v2
- An LLM API key (OpenAI, DeepSeek, OpenRouter, Google Gemini Developer API, or a local Ollama server)

### Steps

1. **Create your config**:
   ```bash
   cd docker
   cp pumpup.example.yaml pumpup.yaml
   ```
   Edit `docker/pumpup.yaml` and set `app.llm.api-key` (plus `app.llm.provider`, `base-url`, and `model` if you are not using OpenAI).

2. **Start the stack** (from `docker/`):
   ```bash
   docker compose up -d
   ```
   This pulls `pumpupai/pumpup:latest` and `pumpupai/pumpup-sandbox:latest` from Docker Hub (`linux/amd64` and `linux/arm64`). To run locally built images instead, build them (`mise run //:build && mise run //:build-local-sandbox`) and run `PUMPUP_IMAGE=pumpup-ce:local PUMPUP_SANDBOX_IMAGE=pumpup-sandbox:local docker compose up -d`.

3. **Sign in**:
   Open <http://localhost:8080> and sign in with the demo account in `docker/users.yaml`:
   - Email: `admin@pumpup.local`
   - Password: `password`

## Managing Users (`users.yaml`)

Users are defined in `docker/users.yaml` (mounted at `/config/users.yaml`). Each entry has `email`, optional `name`, `role` (`ADMIN` or `MEMBER`), and a bcrypt `password` hash. At least one user must have `role: ADMIN`.

Generate a bcrypt hash with Caddy (no local tools required):

```bash
docker run --rm -it caddy:2-alpine caddy hash-password
```

Paste the hash into `docker/users.yaml` wrapped in single quotes (so `$` characters are not interpreted) and restart the `pumpup` container:

```bash
docker compose restart pumpup
```

Replace the default `admin@pumpup.local` demo user before exposing Pump Up outside localhost.

## Production Hardening

### 1. Generate a Real MongoDB CSFLE Encryption Key
Replace the placeholder `app.third-party.mongo.local-encryption-key` in `pumpup.yaml` before storing any OAuth tokens or secrets:

```bash
openssl rand -base64 96 | tr -d '\n'
```

Back up this key separately from MongoDB backups. Losing it makes encrypted tokens and secrets unreadable.

### 2. Terminate HTTPS (Caddy Overlay or Existing LB)
- **No existing LB (single VPS)**: use the bundled Caddy overlay for automatic Let's Encrypt TLS on `:80`/`:443` (with unbuffered SSE streaming):
  ```bash
  PUMPUP_DOMAIN=pumpup.example.com docker compose -f docker-compose.yml -f docker-compose.caddy.yml up -d
  ```
- **Existing LB (Cloudflare Tunnel, ALB, GLB, Traefik, Nginx)**: use the base `docker-compose.yml` on `:8080` and terminate TLS at your LB. Keep proxy read timeouts at `3600s` (or disable buffering) for SSE streams on `/rpc/*`.

In both cases, update `app.core.app-domains` and `app.core.backend-domain` in `docker/pumpup.yaml` to your `https://` origin.

### 3. Drop Root in the `pumpup` Container
The demo `docker-compose.yml` runs `pumpup` as `0:0` so named volumes and `/var/run/docker.sock` work without host setup. On a Linux host in production:

1. Create host directories owned by `1000:1000` for `/var/app/{uploads,data,cache}` and `/tmp/pumpup-{work,scratch}`.
2. Find the host Docker group ID: `DOCKER_GID=$(stat -c %g /var/run/docker.sock)`.
3. Replace `user: "0:0"` with:
   ```yaml
   user: "1000:1000"
   group_add:
     - "${DOCKER_GID}"
   ```

### 4. Host Egress Firewall for Sandbox Containers
Agent `Bash` calls run in ephemeral Docker containers on the `bridge` network with `CapDrop: ALL`, `no-new-privileges`, and a read-only root filesystem. On cloud VMs, block outbound traffic from the Docker bridge to the cloud metadata endpoint (`169.254.169.254`) and internal VPC ranges at your cloud/host firewall, and allow sandbox containers to reach only the host sandbox RPC port (`8090`). Set `"icc": false` in `/etc/docker/daemon.json` to disable sandbox-to-sandbox traffic.

### 5. Optional gVisor (`runsc`) Sandbox Runtime
For kernel-level isolation of agent `Bash` containers on Linux:

1. Install `runsc` following the [gVisor installation guide](https://gvisor.dev/docs/user_guide/install/).
2. Register the runtime with Docker:
   ```bash
   sudo runsc install
   sudo systemctl reload docker
   ```
3. Set `app.agent.sandbox.runtime: runsc` in `pumpup.yaml` and restart `pumpup`.

The `pumpup` server container itself stays on `runc`; only ephemeral agent sandbox containers run under `runsc`.

## Anonymous Telemetry

Pump Up Community Edition sends one anonymous heartbeat on startup and once every 24 hours to `https://numbers.pumpup.com/capture/`. Each instance generates a random UUID stored at `${app.core.data-path}/instance-id`.

**Data sent**: Pump Up version, OS/architecture, configured LLM provider (`openai`/`openai_chat`/`gemini`), and aggregate counts (`users`, `active_users_24h`, `projects`, `agents`, `runs`, `runs_24h`, `forms`, `tables`). No emails, names, domains, prompts, or secrets are sent.

To opt out, set `app.ce.telemetry.enabled: false` in `docker/pumpup.yaml`.
