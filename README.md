<div align="center">

# Pump Up Community Edition

**The operations workspace for AI-native teams.**

[![License: BSL 1.1](https://img.shields.io/badge/license-BSL%201.1-blue.svg)](./LICENSE) [![GitHub stars](https://img.shields.io/github/stars/pumpupai/pumpup?logo=github&logoColor=white&label=stars)](https://github.com/pumpupai/pumpup/stargazers)

[Docs](https://help.pumpup.com) · [Website](https://pumpup.com) · [Discord](https://discord.gg/tnnZEV8wa) · [Discussions](https://github.com/pumpupai/pumpup/discussions) · [Issues](https://github.com/pumpupai/pumpup/issues)

</div>

---

Pump Up runs repeatable business processes with an AI agent and keeps a person in the loop for the parts that need one. An **agent** describes the process; each case runs as a ticket on a shared board, where the agent records what it did, asks for missing information, and requests approval before anything consequential. Every action lands in an append-only history, so the team can verify a run and improve the process from the record.

## Quickstart (Docker Compose)

Start Pump Up Community Edition in two minutes with MongoDB 8 included (no `git` required):

```bash
curl -fsSL https://github.com/pumpupai/pumpup/releases/latest/download/install.sh | bash
# Set your LLM provider and API key in pumpup/pumpup.yaml (OpenAI, DeepSeek, OpenRouter, Gemini, or Ollama)
cd pumpup && docker compose up -d
```

Open `http://localhost:8080` and sign in with the demo account (`admin@pumpup.local` / `password`).

See [docker/README.md](./docker/README.md) for manual tarball download, upgrading, managing users in `users.yaml`, automatic HTTPS with Caddy, and production hardening.

## Build from source

You need [mise](https://mise.jdx.dev), Docker and a local MongoDB 8 replica set. mise installs the JDK, Maven, Node and the other tools.

```bash
mise install
mise run //:build              # frontend, backend and the local image pumpup-ce:local
echo 'APP_LLM_API_KEY=...' > local.env   # your LLM key (OpenAI by default); gitignored, read by dev:server
mise run //:dev:server         # backend with hot reload
mise run //:dev:client         # Vite dev server
mise run //backend:test && mise run //frontend:test
```

The cloud edition source is in `backend/cloud`. We do not support self-hosting it.

## Community

- **Chat with the team & community:** [Join our Discord](https://discord.gg/tnnZEV8wa).

- **Found a bug or rough edge?** [Open an issue](https://github.com/pumpupai/pumpup/issues).
- **Have an idea or question?** [Start a discussion](https://github.com/pumpupai/pumpup/discussions).
- **Want to contribute?** Pull requests are welcome — see [CONTRIBUTING.md](./CONTRIBUTING.md).
- **Found a security issue?** Please report privately — see [SECURITY.md](./SECURITY.md).

## License

[Business Source License 1.1](./LICENSE). You can read, fork and change the code, and pull requests are welcome.

Production use is free for individuals, and for organizations with fewer than 200 employees and less than US$50 million in annual revenue. A larger organization can evaluate it in production for 30 days, then needs a commercial license: sales@pumpup.com. You may not offer it to others as a hosted service. Each version changes to Apache 2.0 four years after its release.

Any organization can use [Pump Up Cloud](https://pumpup.com) in place of self-hosting.
