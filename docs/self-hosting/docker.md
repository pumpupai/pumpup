---
title: "Run with Docker"
description: "Run Pump Up on your own machine with Docker Compose and a model provider of your choice."
---

You'll need Docker with Compose v2 and an API key for OpenAI, Gemini, DeepSeek, or OpenRouter. You can also use a local Ollama server.

## Start a local instance

1. Run the installer. It creates a `pumpup` directory with the Compose files and configuration.

   ```bash
   curl -fsSL https://github.com/pumpupai/pumpup/releases/latest/download/install.sh | bash
   ```

2. Edit `pumpup/pumpup.yaml` and set `app.llm.api-key` to your LLM API key. For providers other than OpenAI, follow the example for your provider in the file.
3. Start Pump Up and MongoDB.

   ```bash
   cd pumpup && docker compose up -d
   ```

4. Open [Pump Up on localhost](http://localhost:8080). Sign in as `admin@pumpup.local` with the demo password `password`.

## View the logs

Run `docker compose logs -f pumpup`. The logs include each request. To reduce logging, set `logging.level.access` to `warn` in `pumpup.yaml`.

## Before you connect services or invite people

The installer generates an encryption key in `pumpup/pumpup.yaml` on first install. Back up the key separately from MongoDB. Replace the demo account before exposing the server outside localhost.

Follow the [production checklist](./production.md) and the [Docker guide in the repository](https://github.com/pumpupai/pumpup/tree/main/docker) for the current configuration and commands.
