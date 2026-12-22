<div align="center">

<h1>
  <a href="./docs/logo/light.svg#gh-light-mode-only"><img src="./docs/logo/light.svg#gh-light-mode-only" alt="Pump Up" height="64"></a>
  <a href="./docs/logo/dark.svg#gh-dark-mode-only"><img src="./docs/logo/dark.svg#gh-dark-mode-only" alt="Pump Up" height="64"></a>
</h1>

**Vibe code agentic workflows and apps**

[![License: BSL 1.1](https://img.shields.io/badge/license-BSL%201.1-blue.svg)](./LICENSE) [![GitHub stars](https://img.shields.io/github/stars/pumpupai/pumpup?logo=github&logoColor=white&label=stars)](https://github.com/pumpupai/pumpup/stargazers)

[Run with Docker](#run-with-docker) · [Try Pump Up Cloud](https://app.pumpup.com) · [Product tour](https://pumpup.com/product) · [Skills](#skills) · [Docs](https://docs.pumpup.com) · [Docs on GitHub](./docs/get-started/introduction.md)


</div>

Pump Up is an agent harness for companies. It provides a platform for creating and managing agentic workflows and apps.

Describe a job you want to automate. Pump Up builds: the agents to run it, the tools they need (like databases and notifications), and a custom app to work with them.

Result: build personalized agentic software which replaces workflow builders (n8n, Zapier) and proprietary SaaS

## How it works

<table align="center">
  <tr>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/describe.jpg"><img src="./assets/readme/describe.jpg" alt="Start from a skill or describe a job in the Assistant message box" width="352" height="160"></a>
      <p><b>Describe the job</b><br>Tell Assistant what to automate or start from a skill. It builds the agents, tools and app.</p>
    </td>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/triggers.jpg"><img src="./assets/readme/triggers.jpg" alt="Daily schedules for Event Scout and Post-Event Follow-Up" width="352" height="160"></a>
      <p><b>Agents run automatically</b><br>Runs triggers on a schedule, from a form submission, or with a webhook.</p>
    </td>
  </tr>
  <tr>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/board.jpg"><img src="./assets/readme/board.jpg" alt="Kanban board showing events waiting for approval and a confirmed signup" width="352" height="160"></a>
      <p><b>Track each run in parallel</b><br>Each card is a separate run. Follow it as it moves between workflow steps.</p>
    </td>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/self-improvement.jpg"><img src="./assets/readme/self-improvement.jpg" alt="Assistant suggests skipping events that conflict with your calendar and adding a form for frequent searches" width="352" height="160"></a>
      <p><b>Self-improvement</b><br>Assistant suggests skill changes based on what you approve, edit or skip.</p>
    </td>
  </tr>
  <tr>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/review.jpg"><img src="./assets/readme/review.jpg" alt="Inbox request with the meetup details, registration link and options to approve or reject" width="352" height="160"></a>
      <p><b>Answer agent requests</b><br>Agents open approvals and info requests in a multi-player Inbox.</p>
    </td>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/trace.jpg"><img src="./assets/readme/trace.jpg" alt="Completed run showing Fetch event details, Wait for signup approval and Signed up" width="352" height="160"></a>
      <p><b>Trace a decision</b><br>See every agent action. Use this to improve future runs.</p>
    </td>
  </tr>
  <tr>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/tables.jpg"><img src="./assets/readme/tables.jpg" alt="Four website audit tasks with task IDs and priorities in a shared table" width="352" height="160"></a>
      <p><b>Interactive tables</b><br>Shared databases for your agents to collaborate with each other and your team.</p>
    </td>
    <td width="378" align="center" valign="top">
      <a href="./assets/readme/report.jpg"><img src="./assets/readme/report.jpg" alt="Sample chart comparing weekly active companies and paying companies against a target" width="352" height="160"></a>
      <p><b>Interactive reports</b><br>Compare trends against a target and explore the data behind each chart.</p>
    </td>
  </tr>
</table>

## Features

### Agent harness

- [x] [Skills](https://docs.pumpup.com/workspace/skills), [AI agents](https://docs.pumpup.com/build/instructions) and [workflows](https://docs.pumpup.com/build/workflows)
- [x] [Skill self-improvement](https://docs.pumpup.com/build/projects#improve-and-change-a-workflow)
- [x] [Webhooks](https://docs.pumpup.com/reference/webhooks), [schedules](https://docs.pumpup.com/runs/schedules), [forms](https://docs.pumpup.com/runs/forms) and [agent triggers](https://docs.pumpup.com/runs/start#start-from-another-agent)
- [x] [Durable execution](https://docs.pumpup.com/reference/architecture#durable-execution) and [automatic retries](https://docs.pumpup.com/reference/architecture#durable-execution)
- [x] [One context per run](https://docs.pumpup.com/reference/architecture#one-context-per-run) with automatic compaction
- [x] [Parallel runs](https://docs.pumpup.com/runs/parallel-runs) and [structured concurrency](https://docs.pumpup.com/reference/architecture#structured-concurrency)
- [x] [Stop, resume](https://docs.pumpup.com/runs/stop-resume) and [auto-resume on reconnect](https://docs.pumpup.com/connections/services#reconnect-a-service)
- [x] [Live workflow updates](https://docs.pumpup.com/build/workflows#change-steps)

### Tools and data

- [x] [Built-in integrations](https://docs.pumpup.com/connections/services) and [custom MCP servers](https://docs.pumpup.com/connections/mcp)
- [x] [Web search and URL reading](https://docs.pumpup.com/get-started/features#tools-and-data)
- [x] [Context files](https://docs.pumpup.com/build/context) and document extraction
- [x] [Shared database tables](https://docs.pumpup.com/build/tables) and [scratch pad](https://docs.pumpup.com/build/context#metadata-and-scratch-pad)
- [x] [In-memory SQL with DuckDB](https://docs.pumpup.com/reference/architecture#python-sandbox)
- [x] [Sandboxed Python](https://docs.pumpup.com/build/python-sandbox)
- [x] [Encrypted secrets and output redaction](https://docs.pumpup.com/connections/secrets)

### User interfaces

- [x] [Shareable and embeddable forms](https://docs.pumpup.com/runs/forms)
- [x] [Table views](https://docs.pumpup.com/build/tables#view-tables)
- [x] [Interactive reports](https://docs.pumpup.com/build/reports)
- [x] [Progress boards](https://docs.pumpup.com/runs/track)
- [x] [Shared inbox](https://docs.pumpup.com/runs/inbox)

### Collaboration

- [x] [Approvals](https://docs.pumpup.com/runs/inbox#handle-an-approval-checkpoint) and [information requests](https://docs.pumpup.com/runs/inbox#answer-an-information-request)
- [x] [Slack integration for agents](https://docs.pumpup.com/connections/services#connect-slack-for-agents)
- [x] [Slack and email notifications](https://docs.pumpup.com/workspace/notifications), plus web push (Cloud)
- [x] [Team access and project permissions](https://docs.pumpup.com/workspace/team)

### Observability

- [x] [Run timelines and step history](https://docs.pumpup.com/runs/track#inspect-a-run)
- [x] [Workspace audit logs](https://docs.pumpup.com/runs/track#where-to-monitor-workflows)
- [x] [Live status and active runs](https://docs.pumpup.com/runs/track#where-to-monitor-workflows)
- [x] [Error and exception alerts](https://docs.pumpup.com/workspace/notifications#what-triggers-notifications)
- [x] [Run analysis and suggested fixes](https://docs.pumpup.com/build/projects#improve-and-change-a-workflow) with Assistant

## Quickstart

[Start free on Pump Up Cloud](https://app.pumpup.com) or run Pump Up locally with Docker.

### Run with Docker

[Install Pump Up Community Edition](https://docs.pumpup.com/self-hosting/docker) with Docker Compose v2.

```bash
curl -fsSL https://github.com/pumpupai/pumpup/releases/latest/download/install.sh | bash
```

Edit `pumpup/pumpup.yaml` and set `app.llm.api-key` to your LLM API key. Then start Pump Up.

```bash
cd pumpup && docker compose up -d
```

Open <http://localhost:8080> and sign in as `admin@pumpup.local` with the password `password`. Before deploying to production, follow the [production checklist](https://docs.pumpup.com/self-hosting/production).

## Skills

When you create a project, choose a skill under **Start from a skill**. Assistant adapts it to your tools and approval rules.

| Skill | What it does |
| --- | --- |
| [Personalized User Onboarding](https://github.com/pumpupai/agentic-company-skills/blob/main/customer-success/personalized-user-onboarding/SKILL.md) | Drafts a welcome email based on what each new user tried and asks for approval before sending |
| [Customer Feedback Hub](https://github.com/pumpupai/agentic-company-skills/blob/main/product/customer-feedback-hub/SKILL.md) | Turns customer calls and notes into feedback tickets |
| [Inbox Cleaner](https://github.com/pumpupai/agentic-company-skills/blob/main/operations/inbox-cleaner/SKILL.md) | Triages Gmail, tracks overdue replies and drafts responses for approval |

[Browse Pump Up skills](https://github.com/pumpupai/agentic-company-skills) · [Explore community skills](https://github.com/pumpupai/awesome-company-skills)

You can also [import custom skills](https://docs.pumpup.com/workspace/skills#add-a-custom-skill-from-github) from any GitHub repository (`SKILL.md` plus optional `scripts/`).

## Community or Cloud

Self-host Pump Up under the [Business Source License](#license) or use Pump Up Cloud.

| Community | Pump Up Cloud | Enterprise |
| --- | --- | --- |
| **Run it yourself** | **We run it for you** | **Features for big companies** |
| Read, fork and change the code | An isolated machine for your organization | Everything in Cloud |
| Full control over your data | Nothing to install or maintain | SAML single sign-on |
| Bring your own API key | Google Workspace SSO | Role-based access control |
| Send notifications through your own SMTP server or Slack webhook | Managed Slack, email and push notifications | Audit logs |
| [Self-host with Docker](#run-with-docker) | [Start free on Cloud](https://cloud.pumpup.com) · [See pricing](https://pumpup.com/pricing) | [Contact us](mailto:support@pumpup.com) |

## Agent architecture

- **Projects, agents and runs**: A project holds the agents, connections, files and tables for one job. An agent has instructions and a workflow of steps. A run executes one case.
- **Workflows and turns**: The workflow defines the allowed steps and transitions (columns on the Progress board). Inside a step, the agent decides which tools and scripts to run.
- **One context per run**: Each run has its own conversation and file workspace. Tools load on demand, large outputs stay in files, and older turns compact automatically. Agents share state across runs through tables and a scratch pad.
- **Durable waits**: Requesting approval, asking for missing info or waiting on child runs ends the turn with no open model call. A reply in the Inbox or a finished child run wakes the next turn.
- **Structured concurrency**: An agent can spawn child runs in the same project to fire-and-forget, wait for all results, or take the first success and cancel the rest.
- **Append-only history**: Every action, step change and human decision is recorded as an event. Stopped, failed or disconnected runs resume from the same step.
- **Live updates**: Edits to instructions or workflow steps apply on the next turn without restarting active runs.

See the [technical reference](https://docs.pumpup.com/reference/architecture) for sandbox isolation, secret redaction and platform limits.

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

## Telemetry

Self-hosted servers send an anonymous daily heartbeat with the version, model provider and aggregate counts, and no names, emails, prompts or secrets. To turn it off, set `app.ce.telemetry.enabled: false`. [See what's collected](./docker/README.md#anonymous-telemetry).

## License

[Business Source License 1.1](./LICENSE).

Production use is free for individuals, and for organizations with fewer than 200 employees and less than US$50 million in annual revenue.

Other organizations may evaluate for non-production and PoCs indefinitely. For production use cases, Pump Up offers a 30-day evaluation period, extended if you [contact us](mailto:sales@pumpup.com).
