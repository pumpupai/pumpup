# PostHog events

Every event the product sends to PostHog. Names follow PostHog's `category:object_action` guide.

**Sent as**: *user* = the internal Mongo user id; *tenant* = the tenant id (one person per tenant); *principal* = the request's user, or the tenant for a system or org-API-key principal. Every backend event carries the tenant as the `company` group. Nothing is sent in test or dev.

## Agent and runs

| Event | Sent as | Key properties | Source |
|---|---|---|---|
| `$ai_trace` | tenant | `run_id`, `agent_id`, `project_id`, `agent`, `step`, `turn`, latency, final status text | `AgentTraceHandler` |
| `$ai_generation` | tenant | model, tokens (output includes thinking; reasoning tokens are the thinking part), latency, full exchange | `AgentTraceHandler` |
| `$ai_span` | tenant | tool name, arguments, result, latency | `AgentTraceHandler` |
| `mcp:tool_call` | tenant; the owner for an assistant turn | `provider`, `connection_id`, `tool`, `project_id`; an agent turn adds `run_id`, `agent_id`, `agent` | `AgentTraceHandler` |
| `run:<event type>` | user named on the event, else tenant | `run_id`, `run_name`, `agent_id`, `project_id`, `step`, `origin`, `public_link` (a form run from a public link), `event_id`, `source`, `summary` | `RunAnalyticsListener` |

## Project operations

| Event | Sent as | Key properties | Source |
|---|---|---|---|
| `project:project_create` / `_update` / `_update_members` / `_update_owner` / `_delete` | principal | `project_id`, `project` | `ProjectService` |
| `project:agent_create` / `_update` / `_delete` | principal | `agent_id`, `agent`, `project_id` | `AgentService` |
| `project:metadata_update`, `project:steps_update`, `project:file_add`, `project:file_remove` | principal | `agent_id`, `agent`, `project_id` | `AgentService` |
| `project:metadata_update`, `project:file_add`, `project:file_remove` (on a project) | principal | `project_id`, `project`; no `agent_id` | `ProjectService` |
| `project:schedule_update` | principal | + `has_schedule` | `AgentService` |
| `project:mcp_connections_update` | principal | `project_id`, `project`, `count` | `ProjectService` |
| `project:form_create` / `_update` / `_public` / `_private` / `_delete` | principal | `project_id`, `form_id` | `FormService` |
| `project:table_create` / `_update` / `_delete` / `_clear` | principal | `project_id`, `table_id` | `TableService` |
| `project:run_delete` | principal | `run_id`, `agent_id`, `project_id` | `RunService` |
| `mcp:connection_connect` / `_disconnect` | principal | `connection_id`, `mcp_host` (host only: a URL can carry a key), `provider`; connect adds `auth` (`oauth` \| `header` \| `none`) | `McpConnectionService` |
| `mcp:connection_connect_failed` | principal | `mcp_host` (host only: a URL can carry a key), `provider`, `reason` | `McpConnectionService` |
| `mcp:schedule_skipped` | principal (tenant system) | `agent_id`, `project_id`, `connection_ids` | `EventIngestService` |
| `settings:secret_create` / `_rotate` / `_delete` | principal | `secret_id`, `secret` (the name, never the value) | `SecretService` |
| `billing:plan_changed` | principal | `from`, `to`, `scheduled` | `BillingService` |
| `billing:credits_low` / `_out` | tenant | `plan` | `BillingService` (Metronome credit alert) |

`provider` is the SPA registry key, or `custom` for a pasted URL.

## Limits

| Event | Sent as | Key properties | Source |
|---|---|---|---|
| `limits:run_start_refused` | principal | `reason`, `plan` | `BillingService` |
| `limits:child_call_refused` | principal (run loop) | `reason` (`depth` / `recursion`), `run_id`, `agent_id`, `project_id`, `plan` | `EventIngestService` |
| `limits:upload_too_large` | principal | — | `GlobalExceptionHandler` |
| `limits:agent_turns_exhausted` | principal (run loop) | `run_id`, `agent_id`, `project_id`, `plan`, `turns` | `RunLoopService` |
| `limits:sandbox_call_limited` | principal | `run_id`, `agent_id`, `project_id`, `plan`, `status`, `exit`, `ms` | `DockerRunExecBackend` |

## Errors

| Event | Sent as | Key properties | Source |
|---|---|---|---|
| `errors:turn_attempts_exhausted` | principal (run loop) | `run_id`, `agent_id`, `project_id`, `plan`, `attempts`, `cause`, `root_cause` | `RunLoopService` |
| `errors:chat_turn_failed` | principal (chat owner) | `project_id`, `plan`, `cause` | `AssistantService` |

## Account

| Event | Sent as | Source |
|---|---|---|
| `user:user_create`, `user:tenant_create` | the new user | `PosthogService` listeners |
| `user:user_delete`, `user:tenant_delete` | principal | `AuthService` |
| `legacy:app_create`, `legacy:ticket_create` | principal | `AppService`, `TicketService` (retired app builder) |

## Errors and logs

| Event | Sent as | Source |
|---|---|---|
| `$exception` (backend) | principal's user id | surfaces `rest`, `rpc`, `scheduled`, `async` |
| `$exception` (frontend) | identified user | autocapture, `PostHogErrorBoundary`, `billing-card-flow` |
| logs | identified user | frontend `log` on production builds |

## Slack alerts

Set up in PostHog (Data pipelines and insight subscriptions), not in the repo. All post to #posthog-inbox.

| Alert | Events | When |
|---|---|---|
| Destination "New sign-up" | `user:user_create`, our own staff left out | each event |
| Destination "Plan changes" | `billing:plan_changed` | each event |
| Destination "Billing, limits and errors alerts" | `limits:run_start_refused` with `reason` = `delinquent`, `errors:turn_attempts_exhausted`, `errors:chat_turn_failed`, `billing:credits_low` / `_out` | each event |
| Insight `zprK6tag` "Run starts refused, last 7 days, by company" | `limits:run_start_refused`, every reason | weekly, Monday 16:00 UTC |

## Person properties

| Property | Set when | Source |
|---|---|---|
| `email`, `name` | every login | `lifecycle.connectBE` |
| `pwa_installed` | `true` once the user opens the installed app; never unset | `lifecycle.connectBE` |
