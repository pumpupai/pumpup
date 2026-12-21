# Dev Notes

- Main Spring boot backend application

# Old Code

- Many old bits of code now lives in the `ignored` section, including pieces we may want to bring back out.

## Agents

- see `domain.sales_v2_automation`
    - includes Event system (using timeseries), AgentLog (agent memory), Agents (i.e. Agentic workflows)
- main algorithm based in `core.ai.agent_v0-1`
    - runs every 5m and runs next best action(s) based on history
    - designed for long-running agents, built internally, with own state
    - (not a continuation-based system)
- helpers throughout codebase, e.g. `prompts`, PromptService, etc.

## WhatApp

- entire UI system, `io.whatsapp`
- custom chatbot, `core.ai.chatbot_v0-2`
- models - `domain.wa_task`

## Google Addon

- entire UI system, views, etc

## PIM

- `core.assistants` - google addon (above), initial slackbot
- `core.connectors` - PIM sync with GSuite and MS Office 365
