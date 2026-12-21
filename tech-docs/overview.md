# Pump Up: Hosted Agent Automation

## The problem

Small teams want agents to run repeatable business processes, but cannot safely automate work they cannot see,
verify, or interrupt. Copying each case into ChatGPT or Claude is manual and ephemeral; a point solution only solves
one job; and a personal agent running on somebody's laptop is a poor home for company work.

Pump Up makes the process durable and shared. The agent can do the routine work, while the team can see every case,
provide missing information, approve consequential decisions, and improve the process from the resulting record.

## Who it is for

The initial users are startup founders and design partners at Series A/B companies in San Francisco. They have
repeatable operational work that is valuable enough to automate but still needs business-specific context, checks,
and human authority.

## The product

A **project** is one job the team wants automated; it groups the agents that do that job and holds the instructions, files, metadata and MCP connections they share. An **agent** describes a repeatable business process: its instructions and its user-defined workflow of ordered
states, owners, and allowed exits. A **run** is one durable case executing that agent, shown as a ticket on the
shared board.

Pump Up's hosted agent moves the run through the agent's workflow. It can record work and decisions, ask a person for
information, request approval, or report an exception. These requests pause progress until the gate is resolved.
The append-only event history records what the agent and people did so the team can verify a run and refine the
agent.

A tenant starts with no agents. A workspace with no projects lands on the new-project page: the owner describes a job, and the assistant builds the project and its agents. A run has three areas: input (data, files and a text request from whoever started it), working (the agent's own state) and output (the result the agent publishes).

Runs can start:

- manually;
- on a schedule; or
- from an inbound webhook.

## Control surfaces

The React application is the operations surface. Users start and inspect runs, work the shared board and the inbox, and answer approval or information requests there. It shows a project's and an agent's definition but edits only their names and context files. It also holds the organization settings: billing, MCP connections, secrets, and the admin's project takeover.

The Assistant, the project's chat, is the authoring surface. The project owner builds and changes the project and its agents (instructions, workflow, metadata, schedule, connections) in one chat with a Pump Up model, where they also review its runs and improve it. Members use it to start, inspect and cancel runs and to work the inbox.

The organization API key authenticates only the inbound trigger webhook.

## Product and architecture boundaries

- The hosted agent runs in the Spring/JVM application and uses Spring AI tool calling, on Gemini (`gemini-4-hydrogen`).
- Agent tools call the same domain services as the application; they do not loop through Pump Up's public HTTP
  surfaces.
- Agent workflow states remain user-created board columns. Approval and information requests are agent actions,
  not special agent step types.
- An agent definition changes in place. There are no revisions; a run reads the live definition.
- The event log remains the durable source of truth for runs, decisions, gates, and audit history.
- The frontend/backend RPC surface remains private application infrastructure.
- There is no general public REST API or public SDK. The only external runtime entrypoint is the inbound trigger webhook.
- The local-agent plugins, the Fern documentation and SDK generation, and the public agent REST API are retired. Their source is parked under `obsolete/` and `ignored/` as reference that does not run.
- The agent has a per-run workspace, web search and fetch, a Bash sandbox (one throwaway container per call), organization secrets as environment variables, and the tools of the MCP servers that an admin has connected.
- Usage is billed in credits (Metronome), paid through Stripe.

## Not built

- Improvements to an agent that the hosted agent writes by itself after a run.
