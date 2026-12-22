---
title: "Agent harness"
description: "How the Pump Up agent harness executes workflows, saves run history, shares data, and runs scripts."
---

The **agent harness** runs the agents you build with Assistant. On each turn, it gives the agent its instructions, the current workflow step, and the tools available to the project. The agent chooses what to do within that step. The [workflow](../build/workflows.md) determines which steps it can move to next.

## Durable execution

Pump Up stores an append-only event log for each run in MongoDB. The log records actions, requests, decisions, and changes of step.

| Event | What Pump Up does |
| --- | --- |
| The agent asks for input or waits for child runs | Saves the current state. No model call stays open while the run waits. An answer or a child run's completion can wake the run. |
| The server restarts | Checks active runs and resumes each one from its last saved position. |
| A turn fails with a temporary error | Tries the turn up to 3 times in total. If all attempts fail, the run shows **Error** and records the reason. |

Event types include `run_created`, `action`, `approval_requested`, `approval_decided`, `elicitation_requested`, `elicitation_provided`, `elicitation_declined`, `exception`, `note`, `runs_started`, `runs_joined`, `results_published`, `run_stopped`.

## One context per run

Each run has its own model conversation (`agent_session`). Two runs of the same agent have separate transcripts. Agents can share records through [tables and the scratch pad](#tables-and-shared-state).

An active run picks up changes to instructions, steps, metadata, and context files on its next turn. A turn in progress finishes with the settings it started with.

## Structured concurrency

An agent calls `startRuns` to start runs of another agent in the same project. The parent can continue immediately or wait for results.

| Strategy | When the parent continues |
| --- | --- |
| Fire-and-forget | As soon as it receives the child run IDs |
| `ALL` | After all children finish, including those that fail |
| `ALL_SUCCESSFUL` | After all children succeed or the first one fails. On failure, Pump Up cancels the remaining children. |
| `ANY_SUCCESSFUL` | After the first success, which cancels the remaining children. If none succeeds, the parent waits for all of them. |

A top-level run can have up to 3 levels of child runs below it. An agent cannot start itself or any agent above it in the same chain of runs.

When the wait ends, Pump Up copies the children's output files to the parent. Deleting a child later leaves those copies intact.

Stopping or deleting a waiting parent stops the active children it is waiting for. Children started without a wait continue independently.

## Tables and shared state

Each table row holds a JSON document of up to **8 KB**. The key must be unique text. Numeric keys are invalid. You can change the key field only when the table is empty.

- **Writes.** Inserts, upserts, and patches use transactions. A Python batch can write up to 1,000 rows. If one row fails, the entire batch fails.
- **Reads.** An agent tool returns up to 100 rows per call. In Python, `pumpup.tables` returns a Polars DataFrame with up to 10,000 rows.
- **Queries.** Queries time out after 5 seconds. Aggregations support `$match`, `$group`, `$project`, `$sort`, `$limit`, `$count`, and `$unwind`.
- **Scratch pad.** Each project has one JSON object of up to 4 KB. Atomic operations include `set`, `setOnce`, `unset`, `inc`, `append`, and `addToSet`.

## Reports

The `pumpup.report` library builds a tree of JSON blocks. Block types include `markdown`, `chart`, `datatable`, `metric`, `group`, `toggle`, `select`, and `media`.

Altair produces Vega-Lite chart specifications. Pump Up stores each dataset as a Parquet file with zstd compression alongside the run's other uploads.

The browser renders charts with external URL loading and expression `eval` disabled. If a dataset exceeds **50,000 rows**, the viewer shows a size warning in that block. The rest of the report still opens.

## Python sandbox

Pump Up creates a fresh Linux sandbox for each shell or Python command and removes it when the command ends. Files in the run's writable workspace can persist between commands.

| Property | Specification |
| --- | --- |
| **Python & packages** | Python 3.14, `uv`, `duckdb`, `polars`, `pandas`, `numpy`, `pyarrow`, `altair`, `openpyxl`, `pypdf`, `python-docx`, `pillow`, `requests`, `httpx2`, `beautifulsoup4`, `pyyaml`, `msgspec` |
| **CLI tools** | `jq`, `ripgrep`, `poppler-utils`, `ImageMagick` |
| **Python library** | `pumpup.tables`, `pumpup.scratchpad`, and `pumpup.report` use a short-lived RPC token for the run's project. |
| **Isolation** | Docker runs commands as a non-root user with a read-only root filesystem and no Linux capabilities. Depending on the deployment, isolation uses gVisor (`runsc`) or `bwrap` namespaces with seccomp. |
| **Read-only directories** | `input/`, `working/`, `output/`, `agent/`, `project/`, `runs/`, `extracted/`, `results/` |
| **Writable space** | Scripts can write to workspace scratch space and `/tmp`. Commands in the same run share a `uv` package cache in `/tmp`. |
| **Time and output limits** | Commands time out after 2 minutes by default. The maximum is 10 minutes. Pump Up captures up to 100 KB of output per command. |

## Credentials and secret scrubbing

Pump Up uses client-side field-level encryption (CSFLE) to store organization [secrets](../connections/secrets.md), MCP OAuth tokens, MCP API key headers, and webhook signing secrets.

The workspace tools redact complete secret values from their output before the model, transcript, or telemetry receives it. This includes shell output. Pump Up checks plain text, JSON escapes, URL encoding, hexadecimal, and standard and URL-safe Base64, including Base64 of values with a trailing newline.

Public forms use Cloudflare Turnstile and a rate limit for each link. Visitors can submit a form without signing in, including from an iframe.

## Connection expiration and auto-resume

An MCP server can reject access with `401` or a `403` response that specifies `insufficient_scope`.

1. Pump Up marks the connection **Reconnect needed** and alerts organization admins.
2. Runs that encounter the problem show **Stopped**. Pump Up skips scheduled runs for the project.
3. An admin [reconnects the service](../connections/services.md#reconnect-a-service).
4. Once all project connections are active, Pump Up resumes the affected runs from their current steps.

## Platform limits

See [Platform limits](./limits.md) for upload sizes, table reads and writes, limits on agent turns, and webhook rates.

## See also

- [Python scripts and sandbox](../build/python-sandbox.md)
- [Tables](../build/tables.md)
- [Reports](../build/reports.md)
- [Parallel runs](../runs/parallel-runs.md)
- [Start runs from a webhook](./webhooks.md)
